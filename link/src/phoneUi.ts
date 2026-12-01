import type { BridgeClientSnapshot, InterfaceBridgeClient } from './bridgeClient'

/**
 * Phone-side Even App WebView UI following Even design tokens:
 * - Light: #FFFFFF bg, #EEEEEE surface, #232323 text, #7B7B7B dim
 * - Dark: #111111 bg, #1A1A1A surface, #FFFFFF text, #8A8A8A dim
 * - Accent: #FEF991 (sparingly for primary controls; never glasses green #3CFA44)
 */
export function mountPhoneUi(root: HTMLElement, client: InterfaceBridgeClient): () => void {
  const style = document.createElement('style')
  style.textContent = `
    :root {
      --bg: #FFFFFF;
      --surface: #EEEEEE;
      --text: #232323;
      --dim: #7B7B7B;
      --input: rgba(35,35,35,0.08);
      --accent: #FEF991;
      --accent-text: #111111;
      --border: rgba(35,35,35,0.12);
    }
    @media (prefers-color-scheme: dark) {
      :root {
        --bg: #111111;
        --surface: #1A1A1A;
        --text: #FFFFFF;
        --dim: #8A8A8A;
        --input: rgba(255,255,255,0.08);
        --accent: #FEF991;
        --accent-text: #111111;
        --border: rgba(255,255,255,0.12);
      }
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: var(--bg);
      color: var(--text);
      line-height: 1.4;
    }
    .wrap { max-width: 560px; margin: 0 auto; padding: 20px; display: grid; gap: 16px; }
    .hdr { display: flex; justify-content: space-between; align-items: baseline; }
    h1 { margin: 0; font-size: 22px; font-weight: 600; letter-spacing: -0.02em; }
    .badge {
      font-size: 11px; font-weight: 600; letter-spacing: 0.04em; text-transform: uppercase;
      padding: 4px 10px; border-radius: 999px; background: var(--surface); border: 1px solid var(--border);
    }
    .badge.ok { background: var(--accent); color: var(--accent-text); border-color: transparent; }
    .panel { background: var(--surface); border-radius: 12px; padding: 16px; display: grid; gap: 10px; }
    .row { display: flex; justify-content: space-between; gap: 12px; font-size: 14px; }
    .lbl { color: var(--dim); }
    label { display: grid; gap: 6px; font-size: 12px; color: var(--dim); text-transform: uppercase; letter-spacing: 0.04em; }
    input {
      width: 100%; padding: 10px 12px; border-radius: 8px; border: 1px solid var(--border);
      background: var(--input); color: var(--text); font-size: 14px; font-family: monospace;
    }
    .actions { display: flex; gap: 10px; flex-wrap: wrap; }
    button {
      border: 1px solid var(--border); background: var(--bg); color: var(--text);
      padding: 10px 14px; border-radius: 8px; font-size: 14px; font-weight: 500; cursor: pointer;
    }
    button.primary { background: var(--accent); color: var(--accent-text); border-color: transparent; }
    button.danger { background: #B3261E; color: #FFFFFF; border-color: transparent; }
    .logs { font-family: monospace; font-size: 12px; color: var(--dim); max-height: 150px; overflow: auto; white-space: pre-wrap; }
  `
  document.head.appendChild(style)

  root.innerHTML = `
    <div class="wrap">
      <div class="hdr">
        <h1>Interface Link</h1>
        <span id="phaseBadge" class="badge">STOPPED</span>
      </div>

      <div class="panel">
        <div class="row"><span class="lbl">Glasses</span><span id="deviceVal">Waiting for bridge</span></div>
        <div class="row"><span class="lbl">Active App</span><span id="activeAppVal">Launcher</span></div>
        <div class="row"><span class="lbl">Authorized Apps</span><span id="appsCountVal">0</span></div>
        <div class="row"><span class="lbl">Glasses Mic</span><span id="micVal">Off</span></div>
        <div id="errRow" class="row" style="display:none"><span class="lbl">Note</span><span id="errVal"></span></div>
      </div>

      <div class="panel">
        <label>
          Local Endpoint
          <input id="endpointInput" type="url" autocomplete="off" spellcheck="false" />
        </label>
        <label>
          Pairing Token (from Interface Connect)
          <input id="tokenInput" type="password" placeholder="Paste pairing token" autocomplete="off" spellcheck="false" />
        </label>
        <div class="actions">
          <button id="saveBtn" class="primary" type="button">Save & Connect</button>
          <button id="reconnectBtn" type="button">Reconnect</button>
          <button id="stopMicBtn" class="danger" type="button" style="display:none">Stop Mic Now</button>
        </div>
      </div>

      <div class="panel">
        <span class="lbl" style="font-size:12px;text-transform:uppercase;letter-spacing:0.04em;">Bridge Log</span>
        <div id="logBox" class="logs"></div>
      </div>
    </div>
  `

  const phaseBadge = root.querySelector('#phaseBadge') as HTMLSpanElement
  const deviceVal = root.querySelector('#deviceVal') as HTMLSpanElement
  const activeAppVal = root.querySelector('#activeAppVal') as HTMLSpanElement
  const appsCountVal = root.querySelector('#appsCountVal') as HTMLSpanElement
  const micVal = root.querySelector('#micVal') as HTMLSpanElement
  const errRow = root.querySelector('#errRow') as HTMLDivElement
  const errVal = root.querySelector('#errVal') as HTMLSpanElement
  const endpointInput = root.querySelector('#endpointInput') as HTMLInputElement
  const tokenInput = root.querySelector('#tokenInput') as HTMLInputElement
  const saveBtn = root.querySelector('#saveBtn') as HTMLButtonElement
  const reconnectBtn = root.querySelector('#reconnectBtn') as HTMLButtonElement
  const stopMicBtn = root.querySelector('#stopMicBtn') as HTMLButtonElement
  const logBox = root.querySelector('#logBox') as HTMLDivElement

  let inputsInitialized = false

  saveBtn.onclick = () => {
    void client.updateConfig(endpointInput.value, tokenInput.value)
  }
  reconnectBtn.onclick = () => {
    client.reconnectNow()
  }
  stopMicBtn.onclick = () => {
    void client.emergencyStopMic()
  }

  return client.subscribe((snap: BridgeClientSnapshot) => {
    if (!inputsInitialized) {
      endpointInput.value = snap.endpointUrl
      inputsInitialized = true
    }
    phaseBadge.textContent = snap.phase
    phaseBadge.className = snap.phase === 'CONNECTED' ? 'badge ok' : 'badge'

    if (snap.deviceInfo) {
      const batt = snap.deviceInfo.status.batteryLevel
      deviceVal.textContent =
        `${snap.deviceInfo.model} (${snap.deviceInfo.status.connectType})` +
        (batt !== undefined ? ` • ${batt}%` : '')
    } else {
      deviceVal.textContent = 'No glasses reported'
    }

    activeAppVal.textContent = snap.activeAppName || snap.activePackage || 'Launcher'
    appsCountVal.textContent = String(snap.apps.length)
    micVal.textContent = snap.micActive
      ? `RECORDING (${snap.audioPacketsSent} frames)`
      : 'Off'
    stopMicBtn.style.display = snap.micActive ? 'inline-block' : 'none'

    if (snap.lastError) {
      errRow.style.display = 'flex'
      errVal.textContent = snap.lastError
    } else {
      errRow.style.display = 'none'
    }

    logBox.textContent = snap.logs.join('\n') || 'Waiting for events…'
  })
}
