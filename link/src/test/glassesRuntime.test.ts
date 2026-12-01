import { describe, expect, it, vi } from 'vitest'
import { AudioInputSource, OsEventTypeList } from '@evenrealities/even_hub_sdk'
import { type BridgeAdapter, GlassesRuntime } from '../glassesRuntime'

function createMockBridge() {
  let eventCb: ((ev: any) => void) | null = null
  let statusCb: ((s: any) => void) | null = null
  let launchCb: ((src: any) => void) | null = null

  const adapter: BridgeAdapter = {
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
    onEvenHubEvent: vi.fn((cb) => {
      eventCb = cb
      return () => {
        eventCb = null
      }
    }),
    onDeviceStatusChanged: vi.fn((cb) => {
      statusCb = cb
      return () => {
        statusCb = null
      }
    }),
    onLaunchSource: vi.fn((cb) => {
      launchCb = cb
      return () => {
        launchCb = null
      }
    }),
  }

  return {
    adapter,
    emitEvent: (ev: any) => eventCb?.(ev),
    emitStatus: (s: any) => statusCb?.(s),
    emitLaunch: (src: any) => launchCb?.(src),
  }
}

describe('GlassesRuntime', () => {
  it('calls createStartUpPageContainer once and uses rebuildPageContainer thereafter', async () => {
    const mock = createMockBridge()
    const runtime = new GlassesRuntime(
      {
        onInput: vi.fn(),
        onLifecycle: vi.fn(),
        onDeviceStatus: vi.fn(),
        onImu: vi.fn(),
        onAudioPcm: vi.fn(),
        onMenuClick: vi.fn(),
        onLog: vi.fn(),
      },
      async () => mock.adapter,
    )

    await runtime.init()
    await runtime.renderPage({
      textContainers: [{ containerId: 1, containerName: 'main', content: 'A', isEventCapture: true }],
    })
    await runtime.renderPage({
      textContainers: [{ containerId: 1, containerName: 'main', content: 'B', isEventCapture: true }],
    })

    expect(mock.adapter.createStartUpPageContainer).toHaveBeenCalledTimes(1)
    expect(mock.adapter.rebuildPageContainer).toHaveBeenCalledTimes(1)
  })

  it('requires startup page before glasses audio/IMU and stops hardware on ABNORMAL_EXIT', async () => {
    const mock = createMockBridge()
    const onLifecycle = vi.fn()
    const onInput = vi.fn()
    const runtime = new GlassesRuntime(
      {
        onInput,
        onLifecycle,
        onDeviceStatus: vi.fn(),
        onImu: vi.fn(),
        onAudioPcm: vi.fn(),
        onMenuClick: vi.fn(),
        onLog: vi.fn(),
      },
      async () => mock.adapter,
    )

    await runtime.init()
    await expect(runtime.setAudioEnabled(true)).rejects.toThrow(/startup page/)

    await runtime.renderPage({
      textContainers: [{ containerId: 1, containerName: 'main', content: 'Ready', isEventCapture: true }],
    })
    await runtime.setAudioEnabled(true)
    await runtime.setImuEnabled(true, 200)
    expect(runtime.isAudioOpen).toBe(true)
    expect(runtime.isImuOpen).toBe(true)

    // Protobuf zero-value omission test: undefined eventType on sysEvent must map to CLICK
    mock.emitEvent({ sysEvent: { eventSource: 2 } })
    expect(onInput).toHaveBeenCalledWith(
      expect.objectContaining({ source: 'RING_R1', gesture: 'CLICK' }),
    )

    // Abnormal exit must immediately stop glasses mic and IMU
    mock.emitEvent({ sysEvent: { eventType: OsEventTypeList.ABNORMAL_EXIT_EVENT } })
    await new Promise((r) => setTimeout(r, 20))
    expect(mock.adapter.audioControl).toHaveBeenCalledWith(false, AudioInputSource.Glasses)
    expect(mock.adapter.imuControl).toHaveBeenCalledWith(false, expect.anything())
    expect(onLifecycle).toHaveBeenCalledWith('ABNORMAL_EXIT', undefined)
  })
})
