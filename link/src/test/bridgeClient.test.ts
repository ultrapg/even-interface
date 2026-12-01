import { describe, expect, it, vi } from 'vitest'
import { WebSocketServer } from 'ws'
import {
  BinaryFrameKind,
  PROTOCOL_VERSION,
  ProtocolMethods,
  decodeBinaryFrame,
  encodeImageDataFrame,
  hmacSha256Hex,
} from '../protocol'
import { InterfaceBridgeClient, type WebSocketLike } from '../bridgeClient'
import { type BridgeAdapter, GlassesRuntime } from '../glassesRuntime'
import { RESERVED_MENU_IDS } from '../launcherUi'
import WebSocket from 'ws'

function createBridgeMock(): BridgeAdapter {
  return {
    createStartUpPageContainer: vi.fn(async () => 0),
    rebuildPageContainer: vi.fn(async () => true),
    textContainerUpgrade: vi.fn(async () => true),
    updateImageRawData: vi.fn(async () => 'success'),
    shutDownPageContainer: vi.fn(async () => true),
    audioControl: vi.fn(async () => true),
    imuControl: vi.fn(async () => true),
    getDeviceInfo: vi.fn(async () => null),
    getLocalStorage: vi.fn(async () => ''),
    setLocalStorage: vi.fn(async () => true),
    onEvenHubEvent: vi.fn(() => () => {}),
    onDeviceStatusChanged: vi.fn(() => () => {}),
    onLaunchSource: vi.fn(() => () => {}),
  }
}

describe('InterfaceBridgeClient end-to-end WebSocket flow', () => {
  it('authenticates via HMAC challenge, syncs launcher, forwards binary image, and cleans up mic on disconnect', async () => {
    const token = 'bridge-e2e-token-999'
    const wss = new WebSocketServer({ host: '127.0.0.1', port: 0 })
    await new Promise<void>((resolve) => wss.once('listening', () => resolve()))
    const addr = wss.address()
    const port = typeof addr === 'object' && addr ? addr.port : 0

    let serverWs: WebSocket | null = null
    const authed = new Promise<void>((resolve, reject) => {
      wss.on('connection', (ws) => {
        serverWs = ws
        const nonce = 'server-nonce-1'
        ws.send(
          JSON.stringify({
            v: PROTOCOL_VERSION,
            type: 'evt',
            method: ProtocolMethods.AUTH_CHALLENGE,
            ts: Date.now(),
            payload: { nonce, protocolVersion: PROTOCOL_VERSION },
          }),
        )
        ws.on('message', (data, isBinary) => {
          if (isBinary) return
          const msg = JSON.parse(data.toString())
          if (msg.method === ProtocolMethods.AUTH_HELLO) {
            const expected = hmacSha256Hex(token, `${nonce}:${PROTOCOL_VERSION}:${msg.payload.clientId}`)
            if (msg.payload.proof !== expected) {
              reject(new Error('HMAC mismatch'))
              ws.close(4001)
              return
            }
            ws.send(
              JSON.stringify({
                v: PROTOCOL_VERSION,
                type: 'res',
                id: msg.id,
                method: ProtocolMethods.AUTH_WELCOME,
                ts: Date.now(),
                payload: { negotiatedVersion: PROTOCOL_VERSION },
              }),
            )
            resolve()
          }
        })
      })
    })

    const bridge = createBridgeMock()
    let client!: InterfaceBridgeClient
    const runtime = new GlassesRuntime(
      {
        onInput: (ev) => client.handleRuntimeInput(ev),
        onLifecycle: (k, c) => client.handleRuntimeLifecycle(k, c),
        onDeviceStatus: (s) => client.handleRuntimeDeviceStatus(s),
        onImu: (x, y, z) => client.handleRuntimeImu(x, y, z),
        onAudioPcm: (p, g) => client.handleRuntimeAudioPcm(p, g),
        onMenuClick: (id) => client.handleRuntimeMenuClick(id),
        onLog: vi.fn(),
      },
      async () => bridge,
    )

    client = new InterfaceBridgeClient(
      runtime,
      { endpointUrl: `ws://127.0.0.1:${port}/v1/link`, token, clientId: 'test-link' },
      (url) => new WebSocket(url) as unknown as WebSocketLike,
    )

    await client.start()
    await authed
    await vi.waitFor(() => expect(client.getSnapshot().phase).toBe('CONNECTED'))

    // Send audio.control(true) from server and wait specifically for the RPC response
    const audioPromise = new Promise<any>((resolve) => {
      const handler = (d: Buffer, isBin: boolean) => {
        if (isBin) return
        const parsed = JSON.parse(d.toString())
        if (parsed.type === 'res' && parsed.id === 'req-audio-1') {
          serverWs!.off('message', handler)
          resolve(parsed)
        }
      }
      serverWs!.on('message', handler)
    })
    serverWs!.send(
      JSON.stringify({
        v: PROTOCOL_VERSION,
        type: 'req',
        id: 'req-audio-1',
        method: ProtocolMethods.AUDIO_CONTROL,
        ts: Date.now(),
        payload: { enabled: true },
      }),
    )
    const audioRes = await audioPromise
    expect(audioRes.payload.enabled).toBe(true)
    expect(client.getSnapshot().micActive).toBe(true)

    // Send binary image frame from server
    serverWs!.send(encodeImageDataFrame(2, 'banner', 1, new Uint8Array([1, 2, 3, 4]), 1))
    await new Promise((r) => setTimeout(r, 40))
    expect(bridge.updateImageRawData).toHaveBeenCalledWith(
      expect.objectContaining({ containerID: 2, containerName: 'banner' }),
    )

    // Contextual menu Launcher action must return to launcher and stop hardware
    client.handleRuntimeMenuClick(RESERVED_MENU_IDS.LAUNCHER)
    await new Promise((r) => setTimeout(r, 30))
    expect(client.getSnapshot().micActive).toBe(false)

    // Test audio frame forwarding from glasses to Connect
    const binaryFramePromise = new Promise<Uint8Array>((resolve) => {
      serverWs!.on('message', (d, isBin) => {
        if (isBin) resolve(new Uint8Array(d as Buffer))
      })
    })
    client.handleRuntimeAudioPcm(new Uint8Array([10, 20, 30, 40]), true)
    const rxBin = decodeBinaryFrame(await binaryFramePromise)
    expect(rxBin.kind).toBe(BinaryFrameKind.AUDIO_PCM)
    expect(rxBin.payload).toEqual(new Uint8Array([10, 20, 30, 40]))

    await client.dispose()
    await new Promise<void>((resolve) => wss.close(() => resolve()))
  })

  it('stops active hardware and clears reconnect timer on SYSTEM_EXIT, and reconnects on FOREGROUND_ENTER', async () => {
    const bridge = createBridgeMock()
    const createdSockets: Array<{ url: string; close: ReturnType<typeof vi.fn>; send: ReturnType<typeof vi.fn>; readyState: number }> = []
    let client!: InterfaceBridgeClient
    const runtime = new GlassesRuntime(
      {
        onInput: (ev) => client.handleRuntimeInput(ev),
        onLifecycle: (k, c) => client.handleRuntimeLifecycle(k, c),
        onDeviceStatus: (s) => client.handleRuntimeDeviceStatus(s),
        onImu: (x, y, z) => client.handleRuntimeImu(x, y, z),
        onAudioPcm: (p, g) => client.handleRuntimeAudioPcm(p, g),
        onMenuClick: (id) => client.handleRuntimeMenuClick(id),
        onLog: vi.fn(),
      },
      async () => bridge,
    )

    client = new InterfaceBridgeClient(
      runtime,
      { endpointUrl: 'ws://127.0.0.1:17420/v1/link', token: 'lifecycle-token', clientId: 'lifecycle-link' },
      (url) => {
        const sock: WebSocketLike & { close: ReturnType<typeof vi.fn>; send: ReturnType<typeof vi.fn> } = {
          readyState: 1,
          binaryType: 'arraybuffer',
          onopen: null,
          onmessage: null,
          onerror: null,
          onclose: null,
          send: vi.fn(),
          close: vi.fn(),
        }
        createdSockets.push({ url, ...sock })
        return sock
      },
    )

    await client.start()
    expect(createdSockets.length).toBe(1)

    // Enable hardware streams, simulate socket drop + pending reconnect timer, then trigger SYSTEM_EXIT
    await runtime.setAudioEnabled(true)
    await runtime.setImuEnabled(true)
    expect(runtime.isAudioOpen).toBe(true)
    expect(runtime.isImuOpen).toBe(true)

    ;(client as unknown as { ws: WebSocketLike | null; scheduleReconnect: () => void }).scheduleReconnect()
    client.handleRuntimeLifecycle('SYSTEM_EXIT', 1)

    expect(client.getSnapshot().micActive).toBe(false)
    expect(client.getSnapshot().imuActive).toBe(false)
    await vi.waitFor(() => {
      expect(bridge.audioControl).toHaveBeenLastCalledWith(false, 'glasses')
      expect(bridge.imuControl).toHaveBeenLastCalledWith(false, 500)
    })

    // Simulate returning to foreground while socket is null -> reconnects immediately
    ;(client as unknown as { ws: WebSocketLike | null }).ws = null
    client.handleRuntimeLifecycle('FOREGROUND_ENTER')
    expect(createdSockets.length).toBe(2)

    await client.dispose()
  })
})
