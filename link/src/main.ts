import { InterfaceBridgeClient } from './bridgeClient'
import { GlassesRuntime } from './glassesRuntime'
import { mountPhoneUi } from './phoneUi'

declare global {
  interface Window {
    __getStateSnapshot?: () => string
    __restoreState?: (raw: string | Record<string, unknown>) => void
  }
}

let clientRef: InterfaceBridgeClient | null = null

const runtime = new GlassesRuntime({
  onInput: (ev) => clientRef?.handleRuntimeInput(ev),
  onLifecycle: (kind, code) => clientRef?.handleRuntimeLifecycle(kind, code),
  onDeviceStatus: (status) => clientRef?.handleRuntimeDeviceStatus(status),
  onImu: (x, y, z) => clientRef?.handleRuntimeImu(x, y, z),
  onAudioPcm: (pcm, fromGlasses) => clientRef?.handleRuntimeAudioPcm(pcm, fromGlasses),
  onMenuClick: (itemId) => clientRef?.handleRuntimeMenuClick(itemId),
  onLog: (msg) => console.debug('[InterfaceLink]', msg),
})

const client = new InterfaceBridgeClient(runtime)
clientRef = client

// Headless WebView state snapshot/restore hooks used by the Even Realities Android host
window.__getStateSnapshot = () => JSON.stringify(client.exportBackgroundState())
window.__restoreState = (raw: string | Record<string, unknown>) => {
  try {
    const parsed = typeof raw === 'string' ? (JSON.parse(raw) as Record<string, unknown>) : raw
    if (parsed && typeof parsed === 'object') {
      client.restoreBackgroundState(parsed)
    }
  } catch {
    // Ignore malformed snapshot
  }
}

const root = document.getElementById('app')
if (root) {
  mountPhoneUi(root, client)
}

window.addEventListener('beforeunload', () => {
  void client.dispose()
})

void client.start()
