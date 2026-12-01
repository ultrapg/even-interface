import {
  type BridgeCapabilities,
  DEFAULT_LINK_PORT,
  type DeviceInfoModel,
  type DeviceStatusModel,
  type GlassesLifecycleKind,
  type ImuSampleModel,
  type InputEventModel,
  LINK_PATH,
  type LauncherAppItem,
  type LinkConnectionPhase,
  PROTOCOL_VERSION,
  type PageLayout,
  ProtocolMethods,
  type TextUpgradeSpec,
  type WireEnvelope,
  decodeBinaryFrame,
  decodeImageDataPayload,
  encodeAudioPcmFrame,
  BinaryFrameKind,
  signAuthChallenge,
} from './protocol'
import { GlassesRuntime } from './glassesRuntime'
import {
  RESERVED_MENU_IDS,
  type LauncherViewState,
  buildDeviceStatusOverlayLayout,
  buildLauncherLayout,
  mergeMenuItems,
} from './launcherUi'

export interface LinkConfig {
  endpointUrl: string
  token: string
  clientId: string
}

export interface WebSocketLike {
  readonly readyState: number
  binaryType: string
  onopen: ((ev: unknown) => void) | null
  onmessage: ((ev: { data: unknown }) => void) | null
  onerror: ((ev: unknown) => void) | null
  onclose: ((ev: { code?: number; reason?: string }) => void) | null
  send(data: string | Uint8Array | ArrayBuffer): void
  close(code?: number, reason?: string): void
}

export type WebSocketFactory = (url: string) => WebSocketLike

export interface BridgeClientSnapshot {
  phase: LinkConnectionPhase
  endpointUrl: string
  hasToken: boolean
  activePackage: string | null
  activeAppName: string | null
  apps: LauncherAppItem[]
  micActive: boolean
  imuActive: boolean
  deviceInfo: DeviceInfoModel | null
  showingDeviceStatus: boolean
  lastError: string | null
  audioPacketsSent: number
  reconnectAttempts: number
  logs: string[]
}

const STORAGE_KEY_CONFIG = 'interface_link.config.v1'

export function defaultEndpointUrl(): string {
  return `ws://127.0.0.1:${DEFAULT_LINK_PORT}${LINK_PATH}`
}

/**
 * Coordinates WebSocket transport, HMAC challenge-response authentication,
 * auto-reconnection, glasses launcher state, and hardware bridge commands.
 */
export class InterfaceBridgeClient {
  private ws: WebSocketLike | null = null
  private disposed = false
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null
  private reconnectAttempt = 0
  private audioSeq = 0
  private authenticated = false
  private config: LinkConfig
  private state: BridgeClientSnapshot
  private listeners = new Set<(snap: BridgeClientSnapshot) => void>()

  constructor(
    private readonly runtime: GlassesRuntime,
    initialConfig?: Partial<LinkConfig>,
    private readonly wsFactory: WebSocketFactory = (url) => new WebSocket(url) as unknown as WebSocketLike,
  ) {
    this.config = {
      endpointUrl: initialConfig?.endpointUrl || defaultEndpointUrl(),
      token: initialConfig?.token || '',
      clientId: initialConfig?.clientId || `interface-link-${Math.random().toString(36).slice(2, 8)}`,
    }
    this.state = {
      phase: 'STOPPED',
      endpointUrl: this.config.endpointUrl,
      hasToken: this.config.token.length > 0,
      activePackage: null,
      activeAppName: null,
      apps: [],
      micActive: false,
      imuActive: false,
      deviceInfo: null,
      showingDeviceStatus: false,
      lastError: null,
      audioPacketsSent: 0,
      reconnectAttempts: 0,
      logs: [],
    }
  }

  getSnapshot(): BridgeClientSnapshot {
    return { ...this.state, apps: [...this.state.apps], logs: [...this.state.logs] }
  }

  subscribe(listener: (snap: BridgeClientSnapshot) => void): () => void {
    this.listeners.add(listener)
    listener(this.getSnapshot())
    return () => {
      this.listeners.delete(listener)
    }
  }

  exportBackgroundState(): Record<string, unknown> {
    return {
      endpointUrl: this.config.endpointUrl,
      token: this.config.token,
      clientId: this.config.clientId,
      activePackage: this.state.activePackage,
      activeAppName: this.state.activeAppName,
      apps: this.state.apps,
    }
  }

  restoreBackgroundState(saved: Record<string, unknown>): void {
    const endpointUrl = typeof saved.endpointUrl === 'string' ? saved.endpointUrl : this.config.endpointUrl
    const token = typeof saved.token === 'string' ? saved.token : this.config.token
    const clientId = typeof saved.clientId === 'string' ? saved.clientId : this.config.clientId
    this.config = { endpointUrl, token, clientId }
    this.state = {
      ...this.state,
      endpointUrl,
      hasToken: token.length > 0,
      activePackage: typeof saved.activePackage === 'string' ? saved.activePackage : this.state.activePackage,
      activeAppName: typeof saved.activeAppName === 'string' ? saved.activeAppName : this.state.activeAppName,
      apps: Array.isArray(saved.apps) ? (saved.apps as LauncherAppItem[]) : this.state.apps,
    }
    this.emitSnapshot()
  }

  async start(): Promise<void> {
    await this.runtime.init().catch((err) => {
      this.appendLog(`Bridge init error: ${String(err)}`)
    })

    // Render initial glasses UI immediately after bridge init without waiting on optional queries
    await this.renderLauncherOnGlasses()

    const deviceInfo = await this.runtime.getDeviceInfo().catch(() => null)
    if (deviceInfo) {
      this.state.deviceInfo = deviceInfo
      this.emitSnapshot()
    }

    // Restore persisted endpoint & token from Even Hub storage if not overridden
    if (!this.config.token) {
      const savedRaw = await this.runtime.getStorage(STORAGE_KEY_CONFIG)
      if (savedRaw) {
        try {
          const parsed = JSON.parse(savedRaw) as Partial<LinkConfig>
          if (parsed.endpointUrl) this.config.endpointUrl = parsed.endpointUrl
          if (parsed.token) this.config.token = parsed.token
          if (parsed.clientId) this.config.clientId = parsed.clientId
          this.state.endpointUrl = this.config.endpointUrl
          this.state.hasToken = this.config.token.length > 0
        } catch {
          // Ignore malformed persisted config
        }
      }
    }

    this.connectNow()
  }

  async updateConfig(endpointUrl: string, token: string): Promise<void> {
    this.config = {
      ...this.config,
      endpointUrl: endpointUrl.trim() || defaultEndpointUrl(),
      token: token.trim(),
    }
    this.state.endpointUrl = this.config.endpointUrl
    this.state.hasToken = this.config.token.length > 0
    this.state.lastError = null
    this.emitSnapshot()
    await this.runtime.setStorage(STORAGE_KEY_CONFIG, JSON.stringify(this.config))
    this.reconnectNow()
  }

  reconnectNow(): void {
    this.clearReconnectTimer()
    this.reconnectAttempt = 0
    this.closeSocketOnly('manual reconnect')
    this.connectNow()
  }

  async emergencyStopMic(): Promise<void> {
    await this.runtime.stopHardwareOnly()
    this.state.micActive = false
    this.state.imuActive = false
    this.emitSnapshot()
    this.sendEvent(ProtocolMethods.EVENT_AUDIO_STATE, { enabled: false })
    if (!this.state.activePackage) {
      await this.renderLauncherOnGlasses()
    }
  }

  async dispose(): Promise<void> {
    this.disposed = true
    this.clearReconnectTimer()
    this.closeSocketOnly('disposing')
    await this.runtime.dispose()
  }

  // ---- Runtime callbacks invoked by GlassesRuntime ----

  handleRuntimeInput(event: InputEventModel): void {
    // Handle launcher navigation locally when no third-party app owns the display
    if (this.state.showingDeviceStatus) {
      if (event.gesture === 'CLICK' || event.gesture === 'DOUBLE_CLICK') {
        this.state.showingDeviceStatus = false
        this.emitSnapshot()
        void this.renderLauncherOnGlasses()
      }
      return
    }

    if (!this.state.activePackage) {
      if (this.state.phase !== 'CONNECTED') {
        if (event.gesture === 'DOUBLE_CLICK') {
          void this.runtime.shutDown(1)
        } else if (event.gesture === 'CLICK') {
          this.reconnectNow()
        }
        return
      }

      if (event.gesture === 'DOUBLE_CLICK') {
        // Official Even Hub exit contract on root page
        void this.runtime.shutDown(1)
        return
      }

      if (event.gesture === 'LIST_SELECT' || event.gesture === 'CLICK') {
        const idx = event.selectedItemIndex ?? 0
        if (this.state.apps.length === 0) {
          if (idx === 1) {
            this.state.showingDeviceStatus = true
            this.emitSnapshot()
            void this.runtime.renderPage(buildDeviceStatusOverlayLayout(this.launcherViewState()))
          }
          return
        }
        if (idx >= 0 && idx < this.state.apps.length) {
          const app = this.state.apps[idx]
          this.appendLog(`Selected app on glasses: ${app.displayName}`)
          this.sendEvent(ProtocolMethods.SESSION_SELECT, {
            packageName: app.packageName,
            displayName: app.displayName,
          })
        } else {
          this.state.showingDeviceStatus = true
          this.emitSnapshot()
          void this.runtime.renderPage(buildDeviceStatusOverlayLayout(this.launcherViewState()))
        }
      }
      return
    }

    this.sendEvent(ProtocolMethods.EVENT_INPUT, event)
  }

  handleRuntimeMenuClick(itemId: number): void {
    if (itemId === RESERVED_MENU_IDS.LAUNCHER) {
      this.state.showingDeviceStatus = false
      this.state.activePackage = null
      this.state.activeAppName = null
      this.emitSnapshot()
      void this.runtime.stopHardwareOnly()
      this.state.micActive = false
      this.state.imuActive = false
      this.sendEvent(ProtocolMethods.SESSION_RETURN_LAUNCHER, {})
      void this.renderLauncherOnGlasses()
      return
    }
    if (itemId === RESERVED_MENU_IDS.RECONNECT) {
      this.reconnectNow()
      return
    }
    if (itemId === RESERVED_MENU_IDS.STOP_MIC) {
      void this.emergencyStopMic()
      return
    }
    if (this.state.activePackage) {
      this.sendEvent(ProtocolMethods.EVENT_INPUT, {
        source: 'UNKNOWN',
        gesture: 'MENU_CLICK',
        menuItemId: itemId,
        timestampMs: Date.now(),
      } satisfies InputEventModel)
    }
  }

  handleRuntimeLifecycle(kind: GlassesLifecycleKind, reasonCode?: number): void {
    this.sendEvent(ProtocolMethods.EVENT_LIFECYCLE, {
      kind,
      reasonCode,
      timestampMs: Date.now(),
    })

    if (kind === 'SYSTEM_EXIT' || kind === 'ABNORMAL_EXIT') {
      if (this.runtime.isAudioOpen || this.runtime.isImuOpen) {
        void this.runtime.stopHardwareOnly()
        this.state.micActive = false
        this.state.imuActive = false
      }
      this.clearReconnectTimer()
      this.emitSnapshot()
      return
    }

    if (kind === 'FOREGROUND_ENTER' && !this.disposed && !this.ws && this.config.token) {
      this.connectNow()
    }
  }

  handleRuntimeDeviceStatus(status: DeviceStatusModel): void {
    const cur = this.state.deviceInfo ?? {
      model: 'G2',
      serialNumber: status.serialNumber,
      status,
    }
    this.state.deviceInfo = {
      ...cur,
      serialNumber: status.serialNumber || cur.serialNumber,
      status,
    }
    this.emitSnapshot()
    this.sendEvent(ProtocolMethods.EVENT_DEVICE_STATUS, status)
  }

  handleRuntimeImu(x: number, y: number, z: number): void {
    const sample: ImuSampleModel = { x, y, z, timestampMs: Date.now() }
    this.sendEvent(ProtocolMethods.EVENT_IMU, sample)
  }

  handleRuntimeAudioPcm(pcm: Uint8Array, fromGlasses: boolean): void {
    if (!this.authenticated || !this.ws || this.ws.readyState !== 1) return
    const seq = this.audioSeq++ & 0xffff
    const frame = encodeAudioPcmFrame(pcm, seq, 1, fromGlasses)
    try {
      this.ws.send(frame)
      this.state.audioPacketsSent++
      if (this.state.audioPacketsSent % 20 === 0) {
        this.emitSnapshot()
      }
    } catch (err) {
      this.appendLog(`Audio send failed: ${String(err)}`)
    }
  }

  // ---- WebSocket transport ----

  private connectNow(): void {
    if (this.disposed) return
    if (!this.config.token) {
      this.state.phase = 'WAITING_FOR_LINK'
      this.state.lastError = 'Pairing token required — enter token from Interface Connect'
      this.emitSnapshot()
      void this.renderLauncherOnGlasses()
      return
    }

    this.state.phase = this.reconnectAttempt > 0 ? 'RECONNECTING' : 'AUTHENTICATING'
    this.state.lastError = null
    this.emitSnapshot()

    try {
      const ws = this.wsFactory(this.config.endpointUrl)
      ws.binaryType = 'arraybuffer'
      this.ws = ws

      ws.onopen = () => {
        this.appendLog(`WebSocket open -> ${this.config.endpointUrl}`)
      }

      ws.onmessage = (ev) => {
        if (typeof ev.data === 'string') {
          void this.handleTextEnvelope(ev.data)
        } else if (ev.data instanceof ArrayBuffer) {
          this.handleBinaryPayload(new Uint8Array(ev.data))
        } else if (ArrayBuffer.isView(ev.data)) {
          const view = ev.data as ArrayBufferView
          this.handleBinaryPayload(new Uint8Array(view.buffer, view.byteOffset, view.byteLength))
        }
      }

      ws.onerror = () => {
        this.state.lastError = `Connection error on ${this.config.endpointUrl}`
        this.emitSnapshot()
      }

      ws.onclose = (ev) => {
        const wasAuthed = this.authenticated
        this.authenticated = false
        this.ws = null
        // Safety rule: never leave glasses mic or IMU running if Interface Connect disconnects
        if (this.runtime.isAudioOpen || this.runtime.isImuOpen) {
          void this.runtime.stopHardwareOnly()
          this.state.micActive = false
          this.state.imuActive = false
        }
        if (!this.disposed) {
          this.state.phase = 'RECONNECTING'
          if (ev.reason) {
            this.state.lastError = `Disconnected (${ev.code ?? 0}): ${ev.reason}`
          } else if (!wasAuthed) {
            this.state.lastError = 'Unable to reach Interface Connect on 127.0.0.1'
          }
          this.emitSnapshot()
          void this.renderLauncherOnGlasses()
          this.scheduleReconnect()
        }
      }
    } catch (err) {
      this.state.phase = 'RECONNECTING'
      this.state.lastError = String(err)
      this.emitSnapshot()
      this.scheduleReconnect()
    }
  }

  private async handleTextEnvelope(raw: string): Promise<void> {
    let env: WireEnvelope
    try {
      env = JSON.parse(raw) as WireEnvelope
    } catch {
      return
    }

    if (env.type === 'ping') {
      this.sendRawEnvelope({
        v: PROTOCOL_VERSION,
        type: 'pong',
        id: env.id,
        ts: Date.now(),
        payload: env.payload,
      })
      return
    }

    if (env.type === 'evt' && env.method === ProtocolMethods.AUTH_CHALLENGE) {
      const nonce = (env.payload as { nonce?: string } | undefined)?.nonce
      if (!nonce) return
      const proof = signAuthChallenge(this.config.token, nonce, PROTOCOL_VERSION, this.config.clientId)
      const capabilities: BridgeCapabilities = {
        canvasWidth: 576,
        canvasHeight: 288,
        colorDepthBits: 4,
        maxContainersPerPage: 12,
        maxTextListContainers: 8,
        maxImageContainers: 4,
        textBrightnessLevels: 5,
        supportsZOrder: true,
        supportsContextualMenu: true,
        supportsGlassesMic: true,
        supportsPhoneMic: false,
        supportsImu: true,
        simulatorMode: false,
        evenHubSdkVersion: '0.0.16',
        bridgeVersion: '0.1.1',
      }
      this.sendRawEnvelope({
        v: PROTOCOL_VERSION,
        type: 'req',
        id: 'auth-hello-1',
        method: ProtocolMethods.AUTH_HELLO,
        ts: Date.now(),
        payload: {
          clientId: this.config.clientId,
          clientName: 'Interface Link',
          protocolVersion: PROTOCOL_VERSION,
          proof,
          capabilities,
          deviceInfo: this.state.deviceInfo,
        },
      })
      return
    }

    if (env.type === 'res' && env.method === ProtocolMethods.AUTH_WELCOME) {
      if (env.error) {
        this.state.lastError = env.error.message
        this.emitSnapshot()
        return
      }
      this.authenticated = true
      this.reconnectAttempt = 0
      this.state.phase = 'CONNECTED'
      this.state.lastError = null
      this.appendLog('Authenticated with Interface Connect')
      this.emitSnapshot()
      await this.renderLauncherOnGlasses()
      return
    }

    if (env.type === 'res' && env.error) {
      this.state.lastError = `${env.error.code}: ${env.error.message}`
      this.emitSnapshot()
      return
    }

    if (env.type !== 'req' || !env.method) return

    try {
      const resultPayload = await this.handleServerRequest(env.method, env.payload)
      this.sendRawEnvelope({
        v: PROTOCOL_VERSION,
        type: 'res',
        id: env.id,
        method: env.method,
        ts: Date.now(),
        payload: resultPayload,
      })
    } catch (err) {
      this.sendRawEnvelope({
        v: PROTOCOL_VERSION,
        type: 'res',
        id: env.id,
        method: env.method,
        ts: Date.now(),
        error: {
          code: 'HARDWARE_UNAVAILABLE',
          message: err instanceof Error ? err.message : String(err),
          retryable: true,
        },
      })
    }
  }

  private async handleServerRequest(method: string, payload: unknown): Promise<Record<string, unknown>> {
    switch (method) {
      case ProtocolMethods.DISPLAY_RENDER_PAGE: {
        const layout = payload as PageLayout
        const mergedLayout: PageLayout = {
          ...layout,
          menuItems: mergeMenuItems(layout.menuItems ?? []),
        }
        await this.runtime.renderPage(mergedLayout)
        this.state.showingDeviceStatus = false
        this.emitSnapshot()
        return { ok: true }
      }

      case ProtocolMethods.DISPLAY_UPDATE_TEXT: {
        const spec = payload as TextUpgradeSpec
        await this.runtime.updateText(spec)
        return { ok: true }
      }

      case ProtocolMethods.DISPLAY_SHOW_LAUNCHER: {
        const p = (payload as { apps?: LauncherAppItem[]; activePackage?: string | null }) ?? {}
        if (Array.isArray(p.apps)) this.state.apps = p.apps
        this.state.activePackage = p.activePackage ?? null
        this.state.activeAppName =
          this.state.apps.find((a) => a.packageName === this.state.activePackage)?.displayName ?? null
        this.state.showingDeviceStatus = false
        this.emitSnapshot()
        await this.renderLauncherOnGlasses()
        return { ok: true }
      }

      case ProtocolMethods.LAUNCHER_SYNC: {
        const p = (payload as { apps?: LauncherAppItem[]; activePackage?: string | null }) ?? {}
        if (Array.isArray(p.apps)) this.state.apps = p.apps
        this.state.activePackage = p.activePackage ?? null
        this.state.activeAppName =
          this.state.apps.find((a) => a.packageName === this.state.activePackage)?.displayName ?? null
        this.emitSnapshot()
        if (!this.state.activePackage && !this.state.showingDeviceStatus) {
          await this.renderLauncherOnGlasses()
        }
        return { ok: true }
      }

      case ProtocolMethods.AUDIO_CONTROL: {
        const p = (payload as { enabled?: boolean }) ?? {}
        const enabled = Boolean(p.enabled)
        const ok = await this.runtime.setAudioEnabled(enabled)
        this.state.micActive = enabled && ok
        this.emitSnapshot()
        this.sendEvent(ProtocolMethods.EVENT_AUDIO_STATE, { enabled: this.state.micActive })
        return { enabled: this.state.micActive }
      }

      case ProtocolMethods.IMU_CONTROL: {
        const p = (payload as { enabled?: boolean; paceMs?: number }) ?? {}
        const enabled = Boolean(p.enabled)
        const ok = await this.runtime.setImuEnabled(enabled, p.paceMs ?? 500)
        this.state.imuActive = enabled && ok
        this.emitSnapshot()
        return { enabled: this.state.imuActive }
      }

      case ProtocolMethods.DEVICE_GET_INFO: {
        const info = await this.runtime.getDeviceInfo()
        if (info) {
          this.state.deviceInfo = info
          this.emitSnapshot()
        }
        return (info ?? {}) as unknown as Record<string, unknown>
      }

      case ProtocolMethods.RECONNECT_TEST: {
        const delayMs = Number((payload as { delayMs?: number })?.delayMs ?? 200)
        setTimeout(() => {
          this.reconnectNow()
        }, Math.max(50, Math.min(2000, delayMs)))
        return { scheduled: true, delayMs }
      }

      default:
        throw new Error(`Unsupported method: ${method}`)
    }
  }

  private handleBinaryPayload(bytes: Uint8Array): void {
    try {
      const frame = decodeBinaryFrame(bytes)
      if (frame.kind === BinaryFrameKind.IMAGE_DATA) {
        const img = decodeImageDataPayload(frame)
        this.runtime.enqueueImage(img.containerId, img.containerName, img.imageBytes)
      }
    } catch (err) {
      this.appendLog(`Binary frame decode error: ${String(err)}`)
    }
  }

  private async renderLauncherOnGlasses(): Promise<void> {
    try {
      await this.runtime.renderPage(buildLauncherLayout(this.launcherViewState()))
    } catch (err) {
      this.appendLog(`Launcher render failed: ${String(err)}`)
    }
  }

  private launcherViewState(): LauncherViewState {
    return {
      phase: this.state.phase,
      apps: this.state.apps,
      activePackage: this.state.activePackage,
      micActive: this.state.micActive,
      deviceInfo: this.state.deviceInfo,
      statusNote: this.state.lastError ?? undefined,
    }
  }

  private sendEvent(method: string, payload: unknown): void {
    if (!this.authenticated) return
    this.sendRawEnvelope({
      v: PROTOCOL_VERSION,
      type: 'evt',
      method,
      ts: Date.now(),
      payload,
    })
  }

  private sendRawEnvelope(env: WireEnvelope): void {
    if (!this.ws || this.ws.readyState !== 1) return
    try {
      this.ws.send(JSON.stringify(env))
    } catch {
      // Socket write errors handled by onclose
    }
  }

  private scheduleReconnect(): void {
    this.clearReconnectTimer()
    this.reconnectAttempt++
    this.state.reconnectAttempts++
    const baseMs = Math.min(5000, 250 * Math.pow(2, Math.min(this.reconnectAttempt - 1, 4)))
    const jitterMs = Math.floor(Math.random() * 150)
    this.reconnectTimer = setTimeout(() => {
      this.connectNow()
    }, baseMs + jitterMs)
  }

  private clearReconnectTimer(): void {
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer)
      this.reconnectTimer = null
    }
  }

  private closeSocketOnly(reason: string): void {
    const ws = this.ws
    this.ws = null
    this.authenticated = false
    if (ws) {
      ws.onclose = null
      ws.onerror = null
      ws.onmessage = null
      ws.onopen = null
      try {
        ws.close(1000, reason)
      } catch {
        // Ignore close errors
      }
    }
  }

  private appendLog(msg: string): void {
    const stamp = new Date().toISOString().slice(11, 19)
    this.state.logs = [`[${stamp}] ${msg}`, ...this.state.logs].slice(0, 30)
    this.emitSnapshot()
  }

  private emitSnapshot(): void {
    const snap = this.getSnapshot()
    this.listeners.forEach((l) => l(snap))
  }
}
