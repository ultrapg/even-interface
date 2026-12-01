import {
  AudioInputSource,
  CreateStartUpPageContainer,
  DeviceConnectType,
  DeviceModel,
  type DeviceInfo,
  type DeviceStatus,
  type EvenHubEvent,
  EventSourceType,
  ImageRawDataUpdateResult,
  ImuReportPace,
  type LaunchSource,
  OsEventTypeList,
  RebuildPageContainer,
  StartUpPageCreateResult,
  TextContainerUpgrade,
  waitForEvenAppBridge,
} from '@evenrealities/even_hub_sdk'
import type {
  DeviceInfoModel,
  DeviceStatusModel,
  GlassesLifecycleKind,
  HardwareConnectType,
  HardwareModel,
  InputEventModel,
  InputGesture,
  InputSource,
  PageLayout,
  TextUpgradeSpec,
} from './protocol'

export interface BridgeAdapter {
  createStartUpPageContainer(container: unknown): Promise<number>
  rebuildPageContainer(container: unknown): Promise<boolean>
  textContainerUpgrade(container: unknown): Promise<boolean>
  updateImageRawData(data: unknown): Promise<string>
  shutDownPageContainer(exitMode?: number): Promise<boolean>
  audioControl(isOpen: boolean, source?: AudioInputSource): Promise<boolean>
  imuControl(isOpen: boolean, reportFrq?: ImuReportPace): Promise<boolean>
  getDeviceInfo(): Promise<DeviceInfo | null>
  getLocalStorage(key: string): Promise<string>
  setLocalStorage(key: string, value: string): Promise<boolean>
  onEvenHubEvent(cb: (event: EvenHubEvent) => void): () => void
  onDeviceStatusChanged(cb: (status: DeviceStatus) => void): () => void
  onLaunchSource(cb: (source: LaunchSource) => void): () => void
}

export interface GlassesRuntimeCallbacks {
  onInput: (event: InputEventModel) => void
  onLifecycle: (kind: GlassesLifecycleKind, reasonCode?: number) => void
  onDeviceStatus: (status: DeviceStatusModel) => void
  onImu: (x: number, y: number, z: number) => void
  onAudioPcm: (pcm: Uint8Array, fromGlasses: boolean) => void
  onMenuClick: (itemId: number) => void
  onLog: (msg: string) => void
}

/**
 * Serializes all Even Hub bridge calls with per-call timeouts, enforces the one-shot
 * `createStartUpPageContainer` contract, coalesces pending image updates per container,
 * and guarantees hardware cleanup (mic/IMU off) on exit or disconnect.
 */
export class GlassesRuntime {
  private bridge: BridgeAdapter | null = null
  private startupCreated = false
  private queue: Promise<void> = Promise.resolve()
  private unsubscribers: Array<() => void> = []
  private audioOpen = false
  private imuOpen = false
  private pendingImageMap = new Map<number, { containerName: string; imageBytes: Uint8Array }>()
  private imagePumpScheduled = false

  constructor(
    private readonly callbacks: GlassesRuntimeCallbacks,
    private readonly bridgeFactory: () => Promise<BridgeAdapter> = () =>
      waitForEvenAppBridge() as Promise<BridgeAdapter>,
  ) {}

  get isStartupCreated(): boolean {
    return this.startupCreated
  }

  get isAudioOpen(): boolean {
    return this.audioOpen
  }

  get isImuOpen(): boolean {
    return this.imuOpen
  }

  async init(): Promise<DeviceInfoModel | null> {
    if (!this.bridge) {
      this.bridge = await this.bridgeFactory()
      this.attachListeners(this.bridge)
    }
    return null
  }

  private attachListeners(bridge: BridgeAdapter): void {
    this.unsubscribers.forEach((u) => u())
    this.unsubscribers = []

    this.unsubscribers.push(
      bridge.onLaunchSource((source) => {
        const kind: GlassesLifecycleKind =
          source === 'glassesMenu' ? 'LAUNCH_GLASSES_MENU' : 'LAUNCH_APP_MENU'
        this.callbacks.onLifecycle(kind)
      }),
    )

    this.unsubscribers.push(
      bridge.onDeviceStatusChanged((status) => {
        this.callbacks.onDeviceStatus(mapDeviceStatus(status))
      }),
    )

    this.unsubscribers.push(
      bridge.onEvenHubEvent((event) => {
        if (event.menuItemClickEvent?.itemID !== undefined) {
          this.callbacks.onMenuClick(event.menuItemClickEvent.itemID)
          return
        }

        if (event.audioEvent?.audioPcm) {
          const fromGlasses = event.audioEvent.source !== AudioInputSource.Phone
          this.callbacks.onAudioPcm(event.audioEvent.audioPcm, fromGlasses)
          return
        }

        if (event.listEvent) {
          const le = event.listEvent
          const rawType = le.eventType ?? OsEventTypeList.CLICK_EVENT
          const gesture = mapOsGesture(rawType, true)
          this.callbacks.onInput({
            source: 'UNKNOWN',
            gesture,
            containerId: le.containerID,
            containerName: le.containerName,
            selectedItemIndex: le.currentSelectItemIndex ?? 0,
            selectedItemName: le.currentSelectItemName,
            timestampMs: Date.now(),
          })
          return
        }

        if (event.textEvent) {
          const te = event.textEvent
          const rawType = te.eventType ?? OsEventTypeList.CLICK_EVENT
          this.callbacks.onInput({
            source: 'UNKNOWN',
            gesture: mapOsGesture(rawType, false),
            containerId: te.containerID,
            containerName: te.containerName,
            timestampMs: Date.now(),
          })
          return
        }

        if (event.sysEvent) {
          const se = event.sysEvent
          const eventType = se.eventType ?? OsEventTypeList.CLICK_EVENT
          if (eventType === OsEventTypeList.IMU_DATA_REPORT && se.imuData) {
            this.callbacks.onImu(se.imuData.x ?? 0, se.imuData.y ?? 0, se.imuData.z ?? 0)
            return
          }
          if (eventType === OsEventTypeList.FOREGROUND_ENTER_EVENT) {
            this.callbacks.onLifecycle('FOREGROUND_ENTER')
            return
          }
          if (eventType === OsEventTypeList.FOREGROUND_EXIT_EVENT) {
            this.callbacks.onLifecycle('FOREGROUND_EXIT')
            return
          }
          if (eventType === OsEventTypeList.ABNORMAL_EXIT_EVENT) {
            void this.stopHardwareOnly()
            this.callbacks.onLifecycle('ABNORMAL_EXIT', se.systemExitReasonCode)
            return
          }
          if (eventType === OsEventTypeList.SYSTEM_EXIT_EVENT) {
            void this.stopHardwareOnly()
            this.callbacks.onLifecycle('SYSTEM_EXIT', se.systemExitReasonCode)
            return
          }

          this.callbacks.onInput({
            source: mapEventSource(se.eventSource),
            gesture: mapOsGesture(eventType, false),
            timestampMs: Date.now(),
          })
        }
      }),
    )
  }

  async renderPage(layout: PageLayout): Promise<boolean> {
    return this.enqueue('renderPage', 5000, async (bridge) => {
      const payload = toEvenHubPagePayload(layout)
      if (!this.startupCreated) {
        const res = await bridge.createStartUpPageContainer(
          CreateStartUpPageContainer.fromJson(payload),
        )
        if (res === StartUpPageCreateResult.success || res === 0) {
          this.startupCreated = true
          return true
        }
        throw new Error(`createStartUpPageContainer failed with code ${res}`)
      }
      const ok = await bridge.rebuildPageContainer(RebuildPageContainer.fromJson(payload))
      if (!ok) {
        throw new Error('rebuildPageContainer returned false')
      }
      return true
    })
  }

  async updateText(spec: TextUpgradeSpec): Promise<boolean> {
    return this.enqueue('updateText', 4000, async (bridge) => {
      const payload = TextContainerUpgrade.fromJson({
        containerID: spec.containerId,
        containerName: spec.containerName,
        content: spec.content,
        contentOffset: spec.contentOffset ?? 0,
        contentLength: spec.contentLength ?? 0,
        ...(spec.textColor !== undefined ? { textColor: spec.textColor } : {}),
      })
      const ok = await bridge.textContainerUpgrade(payload)
      if (!ok) {
        throw new Error(`textContainerUpgrade failed for ${spec.containerName}`)
      }
      return true
    })
  }

  /**
   * Queues an image frame for serial delivery to `updateImageRawData`.
   * Coalesces multiple rapid updates for the same containerID so BLE never backs up.
   */
  enqueueImage(containerId: number, containerName: string, imageBytes: Uint8Array): void {
    this.pendingImageMap.set(containerId, { containerName, imageBytes })
    if (!this.imagePumpScheduled) {
      this.imagePumpScheduled = true
      void this.pumpImages()
    }
  }

  private async pumpImages(): Promise<void> {
    try {
      while (this.pendingImageMap.size > 0) {
        const nextEntry = this.pendingImageMap.entries().next().value as
          | [number, { containerName: string; imageBytes: Uint8Array }]
          | undefined
        if (!nextEntry) break
        const [containerId, data] = nextEntry
        this.pendingImageMap.delete(containerId)
        try {
          await this.enqueue('updateImageRawData', 10000, async (bridge) => {
            const res = await bridge.updateImageRawData({
              containerID: containerId,
              containerName: data.containerName,
              imageData: data.imageBytes,
            })
            if (res !== ImageRawDataUpdateResult.success && res !== 'success') {
              throw new Error(`updateImageRawData failed: ${res}`)
            }
            return true
          })
        } catch (err) {
          this.callbacks.onLog(`Image update error (${data.containerName}): ${String(err)}`)
        }
      }
    } finally {
      this.imagePumpScheduled = false
    }
  }

  async setAudioEnabled(enabled: boolean): Promise<boolean> {
    if (enabled && !this.startupCreated) {
      throw new Error('Cannot enable glasses microphone before startup page container is created')
    }
    return this.enqueue('audioControl', 4000, async (bridge) => {
      const ok = await bridge.audioControl(enabled, AudioInputSource.Glasses)
      if (ok || !enabled) {
        this.audioOpen = enabled && ok
      }
      return ok
    })
  }

  async setImuEnabled(enabled: boolean, paceMs = 500): Promise<boolean> {
    if (enabled && !this.startupCreated) {
      throw new Error('Cannot enable IMU before startup page container is created')
    }
    const pace = normalizeImuPace(paceMs)
    return this.enqueue('imuControl', 4000, async (bridge) => {
      const ok = await bridge.imuControl(enabled, pace)
      if (ok || !enabled) {
        this.imuOpen = enabled && ok
      }
      return ok
    })
  }

  async getDeviceInfo(): Promise<DeviceInfoModel | null> {
    return this.enqueue('getDeviceInfo', 4000, async (bridge) => {
      const info = await bridge.getDeviceInfo()
      if (!info) return null
      return mapDeviceInfo(info)
    })
  }

  async shutDown(exitMode = 1): Promise<boolean> {
    return this.enqueue('shutDownPageContainer', 4000, async (bridge) => {
      return bridge.shutDownPageContainer(exitMode)
    })
  }

  async getStorage(key: string): Promise<string> {
    const bridge = this.bridge
    if (!bridge) return ''
    try {
      return await withTimeout(bridge.getLocalStorage(key), 2500, 'getLocalStorage')
    } catch {
      return ''
    }
  }

  async setStorage(key: string, value: string): Promise<boolean> {
    return this.enqueue('setLocalStorage', 2500, async (bridge) => {
      return bridge.setLocalStorage(key, value)
    }).catch(() => false)
  }

  /**
   * Immediately disables glasses microphone and IMU without tearing down the WebView page.
   * Called on WebSocket disconnect or safety kill-switch.
   */
  async stopHardwareOnly(): Promise<void> {
    if (this.audioOpen) {
      this.audioOpen = false
      await this.enqueue('audioControlOff', 3000, (b) => b.audioControl(false, AudioInputSource.Glasses)).catch(
        () => false,
      )
    }
    if (this.imuOpen) {
      this.imuOpen = false
      await this.enqueue('imuControlOff', 3000, (b) => b.imuControl(false, ImuReportPace.P500)).catch(() => false)
    }
  }

  async dispose(): Promise<void> {
    await this.stopHardwareOnly()
    this.unsubscribers.forEach((u) => u())
    this.unsubscribers = []
  }

  private enqueue<T>(opName: string, timeoutMs: number, task: (bridge: BridgeAdapter) => Promise<T>): Promise<T> {
    const run = this.queue.then(async () => {
      const bridge = this.bridge ?? (await this.bridgeFactory())
      this.bridge = bridge
      return withTimeout(task(bridge), timeoutMs, opName)
    })
    this.queue = run.then(
      () => undefined,
      () => undefined,
    )
    return run
  }
}

export function toEvenHubPagePayload(layout: PageLayout): Record<string, unknown> {
  const textObject = (layout.textContainers ?? []).map((t) => ({
    xPosition: t.x ?? 0,
    yPosition: t.y ?? 0,
    width: t.width ?? 576,
    height: t.height ?? 288,
    borderWidth: t.borderWidth ?? 0,
    borderColor: t.borderColor ?? 15,
    borderRadius: t.borderRadius ?? 0,
    paddingLength: t.paddingLength ?? 4,
    containerID: t.containerId,
    containerName: t.containerName,
    content: t.content,
    isEventCapture: t.isEventCapture ? 1 : 0,
    ...(t.textColor !== undefined ? { textColor: t.textColor } : {}),
    ...(t.zOrderIndex !== undefined ? { zOrderIndex: t.zOrderIndex } : {}),
  }))

  const listObject = (layout.listContainers ?? []).map((l) => ({
    xPosition: l.x ?? 0,
    yPosition: l.y ?? 0,
    width: l.width ?? 576,
    height: l.height ?? 288,
    borderWidth: l.borderWidth ?? 0,
    borderColor: l.borderColor ?? 15,
    borderRadius: l.borderRadius ?? 0,
    paddingLength: l.paddingLength ?? 4,
    containerID: l.containerId,
    containerName: l.containerName,
    isEventCapture: l.isEventCapture === false ? 0 : 1,
    ...(l.zOrderIndex !== undefined ? { zOrderIndex: l.zOrderIndex } : {}),
    itemContainer: {
      itemCount: l.itemContainer.items.length,
      itemWidth: l.itemContainer.itemWidth ?? 0,
      isItemSelectBorderEn: l.itemContainer.showSelectionBorder === false ? 0 : 1,
      itemName: l.itemContainer.items,
    },
  }))

  const imageObject = (layout.imageContainers ?? []).map((i) => ({
    xPosition: i.x ?? 0,
    yPosition: i.y ?? 0,
    width: i.width ?? 160,
    height: i.height ?? 80,
    containerID: i.containerId,
    containerName: i.containerName,
    ...(i.zOrderIndex !== undefined ? { zOrderIndex: i.zOrderIndex } : {}),
  }))

  const total = textObject.length + listObject.length + imageObject.length
  const payload: Record<string, unknown> = {
    containerTotalNum: total,
  }
  if (textObject.length > 0) payload.textObject = textObject
  if (listObject.length > 0) payload.listObject = listObject
  if (imageObject.length > 0) payload.imageObject = imageObject
  if (layout.menuItems && layout.menuItems.length > 0) {
    payload.menuObject = {
      menuItems: layout.menuItems.slice(0, 10).map((m) => ({
        itemID: m.itemId,
        itemName: m.itemName,
      })),
    }
  }
  return payload
}

function mapEventSource(source?: EventSourceType): InputSource {
  switch (source) {
    case EventSourceType.TOUCH_EVENT_FROM_GLASSES_R:
      return 'GLASSES_RIGHT'
    case EventSourceType.TOUCH_EVENT_FROM_RING:
      return 'RING_R1'
    case EventSourceType.TOUCH_EVENT_FROM_GLASSES_L:
      return 'GLASSES_LEFT'
    default:
      return 'UNKNOWN'
  }
}

function mapOsGesture(eventType: number, isList: boolean): InputGesture {
  switch (eventType) {
    case OsEventTypeList.SCROLL_TOP_EVENT:
      return 'SCROLL_UP'
    case OsEventTypeList.SCROLL_BOTTOM_EVENT:
      return 'SCROLL_DOWN'
    case OsEventTypeList.DOUBLE_CLICK_EVENT:
      return 'DOUBLE_CLICK'
    case OsEventTypeList.LONG_PRESS_EVENT:
      return 'LONG_PRESS'
    case OsEventTypeList.LONG_PRESS_RELEASE_EVENT:
      return 'LONG_PRESS_RELEASE'
    case OsEventTypeList.CLICK_EVENT:
    default:
      return isList ? 'LIST_SELECT' : 'CLICK'
  }
}

function mapDeviceStatus(status: DeviceStatus): DeviceStatusModel {
  let connectType: HardwareConnectType = 'NONE'
  switch (status.connectType) {
    case DeviceConnectType.Connecting:
      connectType = 'CONNECTING'
      break
    case DeviceConnectType.Connected:
      connectType = 'CONNECTED'
      break
    case DeviceConnectType.Disconnected:
      connectType = 'DISCONNECTED'
      break
    case DeviceConnectType.ConnectionFailed:
      connectType = 'CONNECTION_FAILED'
      break
    default:
      connectType = 'NONE'
  }
  return {
    serialNumber: status.sn ?? '',
    connectType,
    isWearing: status.isWearing,
    batteryLevel: status.batteryLevel,
    isCharging: status.isCharging,
    isInCase: status.isInCase,
    timestampMs: Date.now(),
  }
}

function mapDeviceInfo(info: DeviceInfo): DeviceInfoModel {
  let model: HardwareModel = 'UNKNOWN'
  switch (info.model) {
    case DeviceModel.G1:
      model = 'G1'
      break
    case DeviceModel.G2:
      model = 'G2'
      break
    case DeviceModel.Ring1:
      model = 'RING1'
      break
  }
  return {
    model,
    serialNumber: info.sn ?? '',
    status: mapDeviceStatus(info.status),
  }
}

function normalizeImuPace(paceMs: number): ImuReportPace {
  const rounded = Math.min(1000, Math.max(100, Math.round(paceMs / 100) * 100))
  return rounded as ImuReportPace
}

function withTimeout<T>(promise: Promise<T>, timeoutMs: number, label: string): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`${label} timed out after ${timeoutMs}ms`)), timeoutMs)
    promise.then(
      (val) => {
        clearTimeout(timer)
        resolve(val)
      },
      (err) => {
        clearTimeout(timer)
        reject(err)
      },
    )
  })
}
