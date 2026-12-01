declare module 'ws' {
  import type { EventEmitter } from 'node:events'

  class WebSocket extends EventEmitter {
    static readonly OPEN: number
    readonly readyState: number
    binaryType: string
    onopen: ((ev: unknown) => void) | null
    onmessage: ((ev: { data: unknown }) => void) | null
    onerror: ((ev: unknown) => void) | null
    onclose: ((ev: { code?: number; reason?: string }) => void) | null
    constructor(address: string)
    send(data: unknown): void
    close(code?: number, reason?: string): void
    on(event: 'message', listener: (data: Buffer, isBinary: boolean) => void): this
    on(event: string, listener: (...args: unknown[]) => void): this
    once(event: 'message', listener: (data: Buffer, isBinary: boolean) => void): this
    once(event: string, listener: (...args: unknown[]) => void): this
  }

  export class WebSocketServer extends EventEmitter {
    constructor(options?: { host?: string; port?: number })
    address(): { port: number; family: string; address: string } | string | null
    on(event: 'connection', listener: (ws: WebSocket) => void): this
    on(event: string, listener: (...args: unknown[]) => void): this
    close(cb?: (err?: Error) => void): void
  }

  export default WebSocket
}
