/**
 * Interface Protocol v1.0 — TypeScript wire codec, types, and HMAC-SHA256 authentication.
 * Byte-for-byte compatible with Kotlin `:protocol` module.
 */

export const PROTOCOL_VERSION = '1.0'
export const DEFAULT_LINK_PORT = 17420
export const LINK_PATH = '/v1/link'
export const HEALTH_PATH = '/v1/health'

export type EnvelopeType = 'req' | 'res' | 'evt' | 'ping' | 'pong'

export type LinkConnectionPhase =
  | 'STOPPED'
  | 'WAITING_FOR_LINK'
  | 'AUTHENTICATING'
  | 'CONNECTED'
  | 'RECONNECTING'
  | 'ERROR'

export type ProtocolErrorCode =
  | 'AUTH_FAILED'
  | 'VERSION_MISMATCH'
  | 'PERMISSION_DENIED'
  | 'NOT_AUTHORIZED'
  | 'SESSION_NOT_ACTIVE'
  | 'DISPLAY_NOT_OWNED'
  | 'MIC_OWNED_BY_OTHER'
  | 'HARDWARE_UNAVAILABLE'
  | 'INVALID_PAYLOAD'
  | 'TIMEOUT'
  | 'RATE_LIMITED'
  | 'INTERNAL_ERROR'

export interface ProtocolError {
  code: ProtocolErrorCode
  message: string
  retryable?: boolean
  details?: string
}

export interface WireEnvelope<T = unknown> {
  v: string
  type: EnvelopeType
  id?: string
  method?: string
  ts: number
  payload?: T
  error?: ProtocolError
}

export const ProtocolMethods = {
  AUTH_CHALLENGE: 'auth.challenge',
  AUTH_HELLO: 'auth.hello',
  AUTH_WELCOME: 'auth.welcome',

  DISPLAY_RENDER_PAGE: 'display.renderPage',
  DISPLAY_UPDATE_TEXT: 'display.updateText',
  DISPLAY_SHOW_LAUNCHER: 'display.showLauncher',

  AUDIO_CONTROL: 'audio.control',
  IMU_CONTROL: 'imu.control',
  DEVICE_GET_INFO: 'device.getInfo',

  LAUNCHER_SYNC: 'launcher.sync',
  SESSION_SELECT: 'session.select',
  SESSION_RETURN_LAUNCHER: 'session.returnLauncher',
  RECONNECT_TEST: 'link.reconnectTest',

  EVENT_INPUT: 'event.input',
  EVENT_LIFECYCLE: 'event.lifecycle',
  EVENT_DEVICE_STATUS: 'event.deviceStatus',
  EVENT_IMU: 'event.imu',
  EVENT_AUDIO_STATE: 'event.audioState',
} as const

export interface BridgeCapabilities {
  canvasWidth: number
  canvasHeight: number
  colorDepthBits: number
  maxContainersPerPage: number
  maxTextListContainers: number
  maxImageContainers: number
  textBrightnessLevels: number
  supportsZOrder: boolean
  supportsContextualMenu: boolean
  supportsGlassesMic: boolean
  supportsPhoneMic: boolean
  supportsImu: boolean
  simulatorMode: boolean
  evenHubSdkVersion: string
  bridgeVersion: string
}

export interface ListItemSpec {
  items: string[]
  itemWidth?: number
  showSelectionBorder?: boolean
}

export interface TextContainerSpec {
  containerId: number
  containerName: string
  x?: number
  y?: number
  width?: number
  height?: number
  content: string
  borderWidth?: number
  borderColor?: number
  borderRadius?: number
  paddingLength?: number
  textColor?: number
  isEventCapture?: boolean
  zOrderIndex?: number
}

export interface ListContainerSpec {
  containerId: number
  containerName: string
  x?: number
  y?: number
  width?: number
  height?: number
  borderWidth?: number
  borderColor?: number
  borderRadius?: number
  paddingLength?: number
  isEventCapture?: boolean
  zOrderIndex?: number
  itemContainer: ListItemSpec
}

export interface ImageContainerSpec {
  containerId: number
  containerName: string
  x?: number
  y?: number
  width?: number
  height?: number
  zOrderIndex?: number
}

export interface MenuItemSpec {
  itemId: number
  itemName: string
}

export interface PageLayout {
  textContainers?: TextContainerSpec[]
  listContainers?: ListContainerSpec[]
  imageContainers?: ImageContainerSpec[]
  menuItems?: MenuItemSpec[]
}

export interface TextUpgradeSpec {
  containerId: number
  containerName: string
  content: string
  contentOffset?: number
  contentLength?: number
  textColor?: number
}

export interface LauncherAppItem {
  packageName: string
  displayName: string
  isActive?: boolean
}

export type InputSource = 'UNKNOWN' | 'GLASSES_RIGHT' | 'RING_R1' | 'GLASSES_LEFT'

export type InputGesture =
  | 'CLICK'
  | 'DOUBLE_CLICK'
  | 'SCROLL_UP'
  | 'SCROLL_DOWN'
  | 'LONG_PRESS'
  | 'LONG_PRESS_RELEASE'
  | 'LIST_SELECT'
  | 'MENU_CLICK'

export interface InputEventModel {
  source: InputSource
  gesture: InputGesture
  containerId?: number
  containerName?: string
  selectedItemIndex?: number
  selectedItemName?: string
  menuItemId?: number
  timestampMs: number
}

export type GlassesLifecycleKind =
  | 'FOREGROUND_ENTER'
  | 'FOREGROUND_EXIT'
  | 'ABNORMAL_EXIT'
  | 'SYSTEM_EXIT'
  | 'LAUNCH_APP_MENU'
  | 'LAUNCH_GLASSES_MENU'

export interface LifecycleEventModel {
  kind: GlassesLifecycleKind
  reasonCode?: number
  timestampMs: number
}

export type HardwareModel = 'UNKNOWN' | 'G1' | 'G2' | 'RING1'
export type HardwareConnectType = 'NONE' | 'CONNECTING' | 'CONNECTED' | 'DISCONNECTED' | 'CONNECTION_FAILED'

export interface DeviceStatusModel {
  serialNumber: string
  connectType: HardwareConnectType
  isWearing?: boolean
  batteryLevel?: number
  isCharging?: boolean
  isInCase?: boolean
  timestampMs: number
}

export interface DeviceInfoModel {
  model: HardwareModel
  serialNumber: string
  status: DeviceStatusModel
}

export interface ImuSampleModel {
  x: number
  y: number
  z: number
  timestampMs: number
}

export const BinaryFrameKind = {
  AUDIO_PCM: 0x01,
  IMAGE_DATA: 0x02,
  FLOW_CONTROL: 0x03,
} as const

export type BinaryFrameKindValue = (typeof BinaryFrameKind)[keyof typeof BinaryFrameKind]

export const ImageEncoding = {
  AUTO: 0,
  GRAY4_PACKED: 1,
  GRAY8: 2,
  PNG: 3,
} as const

export interface BinaryFrame {
  kind: BinaryFrameKindValue
  flags: number
  channelId: number
  seq: number
  streamId: number
  payload: Uint8Array
}

export interface ImageBinaryPayload {
  containerId: number
  containerName: string
  encoding: number
  imageBytes: Uint8Array
}

const MAGIC_0 = 0x45 // 'E'
const MAGIC_1 = 0x49 // 'I'
const WIRE_VERSION = 1
const HEADER_SIZE = 16
const MAX_PAYLOAD_BYTES = 2 * 1024 * 1024

const textEncoder = new TextEncoder()
const textDecoder = new TextDecoder()

export function encodeBinaryFrame(frame: BinaryFrame): Uint8Array {
  if (frame.payload.byteLength > MAX_PAYLOAD_BYTES) {
    throw new Error(`Binary payload exceeds max size: ${frame.payload.byteLength}`)
  }
  const out = new Uint8Array(HEADER_SIZE + frame.payload.byteLength)
  const view = new DataView(out.buffer)
  view.setUint8(0, MAGIC_0)
  view.setUint8(1, MAGIC_1)
  view.setUint8(2, WIRE_VERSION)
  view.setUint8(3, frame.kind)
  view.setUint8(4, frame.flags & 0xff)
  view.setUint8(5, frame.channelId & 0xff)
  view.setUint16(6, frame.seq & 0xffff, false)
  view.setInt32(8, frame.streamId | 0, false)
  view.setInt32(12, frame.payload.byteLength, false)
  out.set(frame.payload, HEADER_SIZE)
  return out
}

export function decodeBinaryFrame(bytes: Uint8Array): BinaryFrame {
  if (bytes.byteLength < HEADER_SIZE) {
    throw new Error(`Binary frame too short: ${bytes.byteLength}`)
  }
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  if (view.getUint8(0) !== MAGIC_0 || view.getUint8(1) !== MAGIC_1) {
    throw new Error('Invalid binary frame magic')
  }
  const version = view.getUint8(2)
  if (version !== WIRE_VERSION) {
    throw new Error(`Unsupported binary frame version: ${version}`)
  }
  const kind = view.getUint8(3) as BinaryFrameKindValue
  if (
    kind !== BinaryFrameKind.AUDIO_PCM &&
    kind !== BinaryFrameKind.IMAGE_DATA &&
    kind !== BinaryFrameKind.FLOW_CONTROL
  ) {
    throw new Error(`Unknown binary frame kind: ${kind}`)
  }
  const flags = view.getUint8(4)
  const channelId = view.getUint8(5)
  const seq = view.getUint16(6, false)
  const streamId = view.getInt32(8, false)
  const payloadLen = view.getInt32(12, false)
  if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_BYTES || bytes.byteLength !== HEADER_SIZE + payloadLen) {
    throw new Error(`Invalid binary frame payload length: ${payloadLen}`)
  }
  const payload = bytes.slice(HEADER_SIZE, HEADER_SIZE + payloadLen)
  return { kind, flags, channelId, seq, streamId, payload }
}

export function encodeAudioPcmFrame(
  pcmBytes: Uint8Array,
  seq: number,
  streamId = 1,
  fromGlasses = true,
): Uint8Array {
  return encodeBinaryFrame({
    kind: BinaryFrameKind.AUDIO_PCM,
    flags: 0x01,
    channelId: fromGlasses ? 0x01 : 0x02,
    seq,
    streamId,
    payload: pcmBytes,
  })
}

export function encodeImageDataFrame(
  containerId: number,
  containerName: string,
  encoding: number,
  imageBytes: Uint8Array,
  seq: number,
): Uint8Array {
  const nameBytes = textEncoder.encode(containerName)
  if (nameBytes.byteLength > 64) {
    throw new Error('containerName exceeds 64 UTF-8 bytes')
  }
  const inner = new Uint8Array(6 + nameBytes.byteLength + imageBytes.byteLength)
  const view = new DataView(inner.buffer)
  view.setInt32(0, containerId | 0, false)
  view.setUint16(4, nameBytes.byteLength, false)
  inner.set(nameBytes, 6)
  inner.set(imageBytes, 6 + nameBytes.byteLength)
  return encodeBinaryFrame({
    kind: BinaryFrameKind.IMAGE_DATA,
    flags: encoding & 0xff,
    channelId: containerId & 0xff,
    seq,
    streamId: containerId | 0,
    payload: inner,
  })
}

export function decodeImageDataPayload(frame: BinaryFrame): ImageBinaryPayload {
  if (frame.kind !== BinaryFrameKind.IMAGE_DATA) {
    throw new Error('Not an IMAGE_DATA frame')
  }
  if (frame.payload.byteLength < 6) {
    throw new Error('IMAGE_DATA payload too short')
  }
  const view = new DataView(frame.payload.buffer, frame.payload.byteOffset, frame.payload.byteLength)
  const containerId = view.getInt32(0, false)
  const nameLen = view.getUint16(4, false)
  if (nameLen < 1 || nameLen > 64 || frame.payload.byteLength < 6 + nameLen) {
    throw new Error(`Invalid containerName length: ${nameLen}`)
  }
  const containerName = textDecoder.decode(frame.payload.subarray(6, 6 + nameLen))
  const imageBytes = frame.payload.slice(6 + nameLen)
  return {
    containerId,
    containerName,
    encoding: frame.flags,
    imageBytes,
  }
}

// Pure-TS RFC 2104 HMAC-SHA256 so authentication works reliably across HTTP, HTTPS, and WebView origins.
const SHA256_K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
])

function rotr(x: number, n: number): number {
  return (x >>> n) | (x << (32 - n))
}

export function sha256(data: Uint8Array): Uint8Array {
  const bitLen = data.byteLength * 8
  const paddedLen = Math.ceil((data.byteLength + 9) / 64) * 64
  const padded = new Uint8Array(paddedLen)
  padded.set(data)
  padded[data.byteLength] = 0x80
  const view = new DataView(padded.buffer)
  view.setUint32(paddedLen - 8, Math.floor(bitLen / 0x100000000), false)
  view.setUint32(paddedLen - 4, bitLen >>> 0, false)

  let h0 = 0x6a09e667
  let h1 = 0xbb67ae85
  let h2 = 0x3c6ef372
  let h3 = 0xa54ff53a
  let h4 = 0x510e527f
  let h5 = 0x9b05688c
  let h6 = 0x1f83d9ab
  let h7 = 0x5be0cd19

  const w = new Uint32Array(64)
  for (let offset = 0; offset < paddedLen; offset += 64) {
    for (let i = 0; i < 16; i++) {
      w[i] = view.getUint32(offset + i * 4, false)
    }
    for (let i = 16; i < 64; i++) {
      const s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3)
      const s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10)
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0
    }
    let a = h0,
      b = h1,
      c = h2,
      d = h3,
      e = h4,
      f = h5,
      g = h6,
      h = h7
    for (let i = 0; i < 64; i++) {
      const S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)
      const ch = (e & f) ^ (~e & g)
      const temp1 = (h + S1 + ch + SHA256_K[i] + w[i]) >>> 0
      const S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)
      const maj = (a & b) ^ (a & c) ^ (b & c)
      const temp2 = (S0 + maj) >>> 0
      h = g
      g = f
      f = e
      e = (d + temp1) >>> 0
      d = c
      c = b
      b = a
      a = (temp1 + temp2) >>> 0
    }
    h0 = (h0 + a) >>> 0
    h1 = (h1 + b) >>> 0
    h2 = (h2 + c) >>> 0
    h3 = (h3 + d) >>> 0
    h4 = (h4 + e) >>> 0
    h5 = (h5 + f) >>> 0
    h6 = (h6 + g) >>> 0
    h7 = (h7 + h) >>> 0
  }

  const out = new Uint8Array(32)
  const outView = new DataView(out.buffer)
  outView.setUint32(0, h0, false)
  outView.setUint32(4, h1, false)
  outView.setUint32(8, h2, false)
  outView.setUint32(12, h3, false)
  outView.setUint32(16, h4, false)
  outView.setUint32(20, h5, false)
  outView.setUint32(24, h6, false)
  outView.setUint32(28, h7, false)
  return out
}

export function hmacSha256Hex(keyStr: string, messageStr: string): string {
  const blockSize = 64
  let key: Uint8Array = textEncoder.encode(keyStr)
  if (key.byteLength > blockSize) {
    key = sha256(key)
  }
  const paddedKey = new Uint8Array(blockSize)
  paddedKey.set(key)

  const oKeyPad = new Uint8Array(blockSize)
  const iKeyPad = new Uint8Array(blockSize)
  for (let i = 0; i < blockSize; i++) {
    oKeyPad[i] = paddedKey[i] ^ 0x5c
    iKeyPad[i] = paddedKey[i] ^ 0x36
  }

  const msg = textEncoder.encode(messageStr)
  const innerInput = new Uint8Array(blockSize + msg.byteLength)
  innerInput.set(iKeyPad)
  innerInput.set(msg, blockSize)
  const innerHash = sha256(innerInput)

  const outerInput = new Uint8Array(blockSize + 32)
  outerInput.set(oKeyPad)
  outerInput.set(innerHash, blockSize)
  const digest = sha256(outerInput)

  let hex = ''
  for (let i = 0; i < digest.byteLength; i++) {
    hex += digest[i].toString(16).padStart(2, '0')
  }
  return hex
}

export function signAuthChallenge(
  token: string,
  nonce: string,
  protocolVersion: string,
  clientId: string,
): string {
  return hmacSha256Hex(token, `${nonce}:${protocolVersion}:${clientId}`)
}
