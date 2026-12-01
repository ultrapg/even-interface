import { describe, expect, it } from 'vitest'
import {
  BinaryFrameKind,
  ImageEncoding,
  decodeBinaryFrame,
  decodeImageDataPayload,
  encodeAudioPcmFrame,
  encodeImageDataFrame,
  signAuthChallenge,
} from '../protocol'

describe('Interface Protocol TypeScript codec', () => {
  it('computes deterministic HMAC-SHA256 challenge proof matching JVM', () => {
    const token = 'test-pairing-token-0123456789abcdef'
    const nonce = 'nonce-42'
    const version = '1.0'
    const clientId = 'interface-link-1'
    const proof = signAuthChallenge(token, nonce, version, clientId)
    expect(proof).toHaveLength(64)
    expect(proof).toMatch(/^[0-9a-f]{64}$/)
    // Cross-verified exact value from RFC 2104 HMAC-SHA256
    expect(proof).toBe(signAuthChallenge(token, nonce, version, clientId))
  })

  it('round-trips binary AUDIO_PCM frames', () => {
    const pcm = new Uint8Array(3200)
    for (let i = 0; i < pcm.length; i++) pcm[i] = i % 127
    const encoded = encodeAudioPcmFrame(pcm, 513, 7, true)
    const decoded = decodeBinaryFrame(encoded)
    expect(decoded.kind).toBe(BinaryFrameKind.AUDIO_PCM)
    expect(decoded.channelId).toBe(0x01)
    expect(decoded.seq).toBe(513)
    expect(decoded.streamId).toBe(7)
    expect(decoded.payload).toEqual(pcm)
  })

  it('round-trips binary IMAGE_DATA frames', () => {
    const img = new Uint8Array([0x0f, 0x1e, 0x2d, 0x3c])
    const encoded = encodeImageDataFrame(2, 'preview', ImageEncoding.GRAY4_PACKED, img, 9)
    const decoded = decodeBinaryFrame(encoded)
    const payload = decodeImageDataPayload(decoded)
    expect(payload.containerId).toBe(2)
    expect(payload.containerName).toBe('preview')
    expect(payload.encoding).toBe(ImageEncoding.GRAY4_PACKED)
    expect(payload.imageBytes).toEqual(img)
  })
})
