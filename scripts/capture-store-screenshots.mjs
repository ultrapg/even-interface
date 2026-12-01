#!/usr/bin/env node
/**
 * Captures submission-ready Even Hub App Store screenshots for Interface Link
 * directly from the production `link/dist/` bundle running inside `evenhub-simulator`.
 */
import crypto from 'node:crypto'
import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'
import { spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { WebSocketServer } from '../link/node_modules/ws/wrapper.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const ROOT_DIR = path.resolve(__dirname, '..')
const DIST_DIR = path.join(ROOT_DIR, 'link', 'dist')
const OUT_RAW = path.join(ROOT_DIR, 'store-assets', 'evenhub', 'raw')
const OUT_PHONE = path.join(ROOT_DIR, 'store-assets', 'evenhub', 'phone')

const HTTP_PORT_A = 14180
const HTTP_PORT_B = 14181
const SIM_PORT_A = 19910
const SIM_PORT_B = 19911
const PAIRING_TOKEN = 'store-capture-token-0123456789abcdef'
const PROTOCOL_VERSION = '1.0'

fs.mkdirSync(OUT_RAW, { recursive: true })
fs.mkdirSync(OUT_PHONE, { recursive: true })

function mimeType(filePath) {
  if (filePath.endsWith('.html')) return 'text/html; charset=utf-8'
  if (filePath.endsWith('.js')) return 'application/javascript; charset=utf-8'
  if (filePath.endsWith('.css')) return 'text/css; charset=utf-8'
  if (filePath.endsWith('.png')) return 'image/png'
  if (filePath.endsWith('.svg')) return 'image/svg+xml'
  return 'application/octet-stream'
}

function startStaticServer(port, wsPortForAutoPair) {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      const reqPath = (req.url || '/').split('?')[0]
      const rel = reqPath === '/' ? 'index.html' : reqPath.replace(/^\/+/, '')
      const abs = path.join(DIST_DIR, rel)
      if (!abs.startsWith(DIST_DIR) || !fs.existsSync(abs)) {
        res.writeHead(404)
        res.end('Not Found')
        return
      }
      if (rel === 'index.html' && wsPortForAutoPair) {
        let html = fs.readFileSync(abs, 'utf8')
        const autoScript = `
<script>
(function tryConnect() {
  var endpoint = document.getElementById('endpointInput');
  var token = document.getElementById('tokenInput');
  var btn = document.getElementById('saveBtn');
  if (endpoint && token && btn && typeof btn.onclick === 'function') {
    endpoint.value = 'ws://127.0.0.1:${wsPortForAutoPair}/v1/link';
    token.value = '${PAIRING_TOKEN}';
    console.log('[StoreCapture] Auto-pairing Interface Link');
    btn.click();
    return;
  }
  setTimeout(tryConnect, 100);
})();
</script>`
        html = html.replace('</body>', `${autoScript}\n</body>`)
        res.writeHead(200, {
          'Content-Type': 'text/html; charset=utf-8',
          'Cache-Control': 'no-store',
        })
        res.end(html)
        return
      }
      res.writeHead(200, {
        'Content-Type': mimeType(abs),
        'Cache-Control': 'no-store',
      })
      fs.createReadStream(abs).pipe(res)
    })
    server.listen(port, '127.0.0.1', () => resolve(server))
  })
}

function encodeImageDataFrame(containerId, containerName, encoding, imageBytes, seq) {
  const nameBytes = Buffer.from(containerName, 'utf8')
  const inner = Buffer.alloc(6 + nameBytes.length + imageBytes.length)
  inner.writeInt32BE(containerId, 0)
  inner.writeUInt16BE(nameBytes.length, 4)
  nameBytes.copy(inner, 6)
  Buffer.from(imageBytes).copy(inner, 6 + nameBytes.length)

  const out = Buffer.alloc(16 + inner.length)
  out[0] = 0x45 // 'E'
  out[1] = 0x49 // 'I'
  out[2] = 1    // version
  out[3] = 0x02 // IMAGE_DATA
  out[4] = encoding & 0xff
  out[5] = containerId & 0xff
  out.writeUInt16BE(seq & 0xffff, 6)
  out.writeInt32BE(containerId, 8)
  out.writeInt32BE(inner.length, 12)
  inner.copy(out, 16)
  return out
}

function buildDemoBadgePng(width, height) {
  const raw = Buffer.alloc((width + 1) * height)
  for (let y = 0; y < height; y++) {
    const rowStart = y * (width + 1)
    raw[rowStart] = 0
    for (let x = 0; x < width; x++) {
      const border = x < 3 || y < 3 || x >= width - 3 || y >= height - 3
      const innerRing =
        Math.hypot(x - width / 2, y - height / 2) >= 22 &&
        Math.hypot(x - width / 2, y - height / 2) <= 27
      const centerBar = Math.abs(y - height / 2) <= 3 && Math.abs(x - width / 2) <= 14
      const grid = (x % 16 === 0 || y % 16 === 0) && x > 6 && y > 6 && x < width - 6 && y < height - 6
      raw[rowStart + 1 + x] = border || innerRing || centerBar ? 245 : grid ? 90 : 12
    }
  }
  const idat = zlib.deflateSync(raw)
  function chunk(tag, data) {
    const len = Buffer.alloc(4)
    len.writeUInt32BE(data.length, 0)
    const t = Buffer.from(tag, 'ascii')
    const crc = Buffer.alloc(4)
    crc.writeUInt32BE(zlib.crc32(Buffer.concat([t, data])) >>> 0, 0)
    return Buffer.concat([len, t, data, crc])
  }
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8
  ihdr[9] = 0
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    chunk('IDAT', idat),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

async function waitForSimulatorReady(simPort) {
  for (let i = 0; i < 40; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${simPort}/api/ping`)
      if (res.ok) return
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 300))
  }
  throw new Error(`Simulator automation port ${simPort} did not respond`)
}

async function waitForConsoleCount(simPort, minEntries) {
  for (let i = 0; i < 40; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${simPort}/api/console`)
      const json = await res.json()
      if ((json.total || 0) >= minEntries) return json
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 250))
  }
  return { entries: [], total: 0 }
}

async function saveScreenshot(simPort, urlPath, outFile) {
  const res = await fetch(`http://127.0.0.1:${simPort}${urlPath}`)
  if (!res.ok) throw new Error(`Failed screenshot ${urlPath}: HTTP ${res.status}`)
  const buf = Buffer.from(await res.arrayBuffer())
  fs.writeFileSync(outFile, buf)
  console.log(`Captured ${path.relative(ROOT_DIR, outFile)} (${buf.length} bytes)`)
}

function launchSimulator(httpPort, simPort) {
  const proc = spawn(
    'evenhub-simulator',
    [`http://127.0.0.1:${httpPort}`, '--automation-port', String(simPort)],
    { stdio: ['ignore', 'pipe', 'pipe'], detached: true },
  )
  return proc
}

async function stopProcess(proc) {
  if (!proc || !proc.pid) return
  try {
    process.kill(-proc.pid, 'SIGTERM')
  } catch {
    // ignore
  }
  await new Promise((r) => setTimeout(r, 500))
  try {
    process.kill(-proc.pid, 'SIGKILL')
  } catch {
    // ignore
  }
}

async function captureUnpairedPhase() {
  const httpServer = await startStaticServer(HTTP_PORT_A, 0)
  const sim = launchSimulator(HTTP_PORT_A, SIM_PORT_A)
  try {
    await waitForSimulatorReady(SIM_PORT_A)
    await waitForConsoleCount(SIM_PORT_A, 3)
    await new Promise((r) => setTimeout(r, 900))
    await saveScreenshot(SIM_PORT_A, '/api/screenshot/glasses', path.join(OUT_RAW, '05-glasses-first-run-pairing.png'))
    await saveScreenshot(SIM_PORT_A, '/api/screenshot/webview', path.join(OUT_PHONE, '02-phone-webview-pairing.png'))
  } finally {
    await stopProcess(sim)
    await new Promise((r) => httpServer.close(r))
  }
}

async function bindCaptureWebSocketServer(preferredPort) {
  const tryListen = (port) =>
    new Promise((resolve, reject) => {
      const server = new WebSocketServer({ host: '127.0.0.1', port })
      const onError = (err) => {
        server.off('listening', onListening)
        reject(err)
      }
      const onListening = () => {
        server.off('error', onError)
        resolve(server)
      }
      server.once('error', onError)
      server.once('listening', onListening)
    })

  try {
    return await tryListen(preferredPort)
  } catch (err) {
    if (err && err.code === 'EADDRINUSE') {
      return await tryListen(0)
    }
    throw err
  }
}

async function captureConnectedPhases() {
  const wss = await bindCaptureWebSocketServer(17420)
  const wsPort = wss.address().port

  let peerWs = null
  const pending = new Map()
  let reqSeq = 1

  const authedPromise = new Promise((resolve, reject) => {
    const authTimeout = setTimeout(() => {
      reject(new Error('Timed out waiting for Interface Link WebSocket authentication'))
    }, 20000)
    wss.on('connection', (ws) => {
      peerWs = ws
      const nonce = 'store-nonce-1'
      ws.send(
        JSON.stringify({
          v: PROTOCOL_VERSION,
          type: 'evt',
          method: 'auth.challenge',
          ts: Date.now(),
          payload: { nonce, protocolVersion: PROTOCOL_VERSION },
        }),
      )
      ws.on('message', (data, isBin) => {
        if (isBin) return
        const env = JSON.parse(data.toString())
        if (env.method === 'auth.hello') {
          const expected = crypto
            .createHmac('sha256', PAIRING_TOKEN)
            .update(`${nonce}:${PROTOCOL_VERSION}:${env.payload.clientId}`)
            .digest('hex')
          if (env.payload.proof !== expected) {
            clearTimeout(authTimeout)
            reject(new Error('HMAC mismatch during store screenshot capture'))
            ws.close(4001)
            return
          }
          ws.send(
            JSON.stringify({
              v: PROTOCOL_VERSION,
              type: 'res',
              id: env.id,
              method: 'auth.welcome',
              ts: Date.now(),
              payload: {
                negotiatedVersion: PROTOCOL_VERSION,
                peerId: 'store-capture',
                serverTimeMs: Date.now(),
              },
            }),
          )
          clearTimeout(authTimeout)
          resolve()
          return
        }
        if (env.type === 'res' && env.id && pending.has(env.id)) {
          const fn = pending.get(env.id)
          pending.delete(env.id)
          fn(env)
        }
      })
    })
  })

  function rpc(method, payload) {
    return new Promise((resolve, reject) => {
      const id = `rpc-${reqSeq++}`
      const timer = setTimeout(() => {
        pending.delete(id)
        reject(new Error(`RPC ${method} timed out`))
      }, 6000)
      pending.set(id, (res) => {
        clearTimeout(timer)
        if (res.error) reject(new Error(res.error.message))
        else resolve(res)
      })
      peerWs.send(
        JSON.stringify({
          v: PROTOCOL_VERSION,
          type: 'req',
          id,
          method,
          ts: Date.now(),
          payload,
        }),
      )
    })
  }

  const httpServer = await startStaticServer(HTTP_PORT_B, wsPort)
  const sim = launchSimulator(HTTP_PORT_B, SIM_PORT_B)
  try {
    await waitForSimulatorReady(SIM_PORT_B)
    await authedPromise
    await new Promise((r) => setTimeout(r, 800))

    // 1. Connected launcher with authorized Android apps synced
    await rpc('launcher.sync', {
      apps: [
        { packageName: 'com.eveninterface.example.hellodisplay', displayName: 'Hello Display', isActive: true },
        { packageName: 'com.eveninterface.example.interactivenav', displayName: 'Interactive Nav', isActive: false },
        { packageName: 'com.eveninterface.example.micmonitor', displayName: 'Mic Monitor', isActive: false },
        { packageName: 'com.eveninterface.example.devicemonitor', displayName: 'Device Monitor', isActive: false },
      ],
      activePackage: null,
    })
    await new Promise((r) => setTimeout(r, 700))
    await saveScreenshot(SIM_PORT_B, '/api/screenshot/glasses', path.join(OUT_RAW, '01-glasses-launcher-connected.png'))
    await saveScreenshot(SIM_PORT_B, '/api/screenshot/webview', path.join(OUT_PHONE, '01-phone-webview-connected.png'))

    // 2. Active Android app rendering text + binary PNG image
    await rpc('display.renderPage', {
      textContainers: [
        {
          containerId: 1,
          containerName: 'helloHdr',
          x: 0,
          y: 0,
          width: 576,
          height: 54,
          borderWidth: 1,
          borderColor: 10,
          borderRadius: 4,
          content: 'HELLO DISPLAY  •  NATIVE ANDROID SDK',
          textColor: 4,
          isEventCapture: false,
          zOrderIndex: 1,
        },
        {
          containerId: 2,
          containerName: 'helloBody',
          x: 0,
          y: 66,
          width: 400,
          height: 222,
          content:
            'Rendered over AIDL -> Interface Connect\n\nProtocol: v1.0 (127.0.0.1)\nImage transfer: Binary WS + LZ4\nControls: G2 Temple & R1 Ring',
          textColor: 4,
          isEventCapture: true,
          zOrderIndex: 2,
        },
      ],
      imageContainers: [
        {
          containerId: 3,
          containerName: 'badge',
          x: 420,
          y: 96,
          width: 120,
          height: 80,
          zOrderIndex: 3,
        },
      ],
      menuItems: [
        { itemId: 1, itemName: 'Refresh' },
      ],
    })
    peerWs.send(encodeImageDataFrame(3, 'badge', 3, buildDemoBadgePng(120, 80), 1))
    await new Promise((r) => setTimeout(r, 1200))
    await saveScreenshot(SIM_PORT_B, '/api/screenshot/glasses', path.join(OUT_RAW, '02-glasses-app-hello-display.png'))

    // 3. Interactive List Navigation (G2 & R1)
    await rpc('display.renderPage', {
      textContainers: [
        {
          containerId: 1,
          containerName: 'navHdr',
          x: 0,
          y: 0,
          width: 576,
          height: 48,
          borderWidth: 1,
          borderColor: 8,
          borderRadius: 4,
          content: 'INTERACTIVE NAV  •  G2 / R1 RING',
          textColor: 4,
          isEventCapture: false,
        },
      ],
      listContainers: [
        {
          containerId: 2,
          containerName: 'navList',
          x: 0,
          y: 56,
          width: 576,
          height: 232,
          isEventCapture: true,
          itemContainer: {
            items: [
              'Daily Briefing & Agenda',
              'Active Android Notifications',
              'Voice Note (16 kHz PCM)',
              'Device Telemetry & IMU',
            ],
            showSelectionBorder: true,
          },
        },
      ],
      menuItems: [
        { itemId: 1, itemName: 'Reset Home' },
      ],
    })
    await new Promise((r) => setTimeout(r, 700))
    await saveScreenshot(SIM_PORT_B, '/api/screenshot/glasses', path.join(OUT_RAW, '03-glasses-interactive-list.png'))

    // 4. Built-in Diagnostics & Telemetry View
    await rpc('display.renderPage', {
      textContainers: [
        {
          containerId: 1,
          containerName: 'diagHdr',
          x: 0,
          y: 0,
          width: 576,
          height: 54,
          borderWidth: 1,
          borderColor: 10,
          borderRadius: 4,
          content: 'INTERFACE DIAGNOSTICS  •  PASS 10/10',
          textColor: 4,
          isEventCapture: false,
        },
        {
          containerId: 2,
          containerName: 'diagBody',
          x: 0,
          y: 64,
          width: 576,
          height: 224,
          paddingLength: 6,
          content:
            'Link: 127.0.0.1:17420 (HMAC-SHA256 OK)\nRTT Latency: avg 2 ms (min 1 ms, max 4 ms)\nDisplay: 576x288 4-bit • Text/List/PNG OK\nAudio Ready: 16 kHz mono PCM (explicit start)',
          textColor: 4,
          isEventCapture: true,
        },
      ],
    })
    await new Promise((r) => setTimeout(r, 700))
    await saveScreenshot(SIM_PORT_B, '/api/screenshot/glasses', path.join(OUT_RAW, '04-glasses-diagnostics-status.png'))
  } finally {
    await stopProcess(sim)
    await new Promise((r) => httpServer.close(r))
    await new Promise((r) => wss.close(r))
  }
}

async function main() {
  console.log('Phase A: Capturing unpaired first-run screenshots...')
  await captureUnpairedPhase()
  console.log('Phase B: Capturing connected launcher, app render, list, and diagnostics screenshots...')
  await captureConnectedPhases()
  console.log('Done capturing all store screenshots.')
}

main().catch((err) => {
  console.error(err)
  process.exit(1)
})
