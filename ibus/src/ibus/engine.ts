// 晶格语音 IBus 引擎（dbus-next 实现，替代 node-gtk vfunc 方案）。
// 实现 org.freedesktop.IBus.Engine 服务接口：daemon 调方法（ProcessKeyEvent/FocusIn/...），
// 我们发信号（CommitText/UpdateAuxiliaryText/...）。同时实现 org.freedesktop.IBus.Service。
//
// 交互（与 Android 晶格语音面板一致）：
//   - PTT：按住热键（默认右 Alt）开始录音（豆包流式 ASR），松开结束并上屏；
//   - 取消：录音中按 Esc 中止、不上屏；
//   - 其余按键全部放行（返回 false）。
import * as dbus from 'dbus-next'
import type { Config } from '../config.ts'
import { loadConfig } from '../config.ts'
import type { AsrSession } from '../asr/types.ts'
import { DoubaoSession } from '../asr/session.ts'
import { YuanbaoSession } from '../asr/yuanbao-session.ts'
import { MicCapture } from '../asr/audio.ts'
import { ibusTextVariant } from './ibus-text.ts'

const { Interface, ACCESS_READ, ACCESS_WRITE } = dbus.interface

// keysym（X11 标准值，与 IBUS_KEY_* 一致）
const KEY_RETURN = 65293
const KEY_ESCAPE = 65307
const RELEASE_MASK = 1 << 30

// 热键名 → keyval 候选（X11 keysym）。右 Alt 在不同布局下可能报 Alt_R(0xffea) 或
// AltGr / ISO_Level3_Shift(0xfe03)，两个都认。
const HOTKEY_KEYSYMS: Readonly<Record<string, readonly number[]>> = {
  F1: [65470],
  F2: [65471],
  F3: [65472],
  F4: [65473],
  F5: [65474],
  F6: [65475],
  F7: [65476],
  F8: [65477],
  F9: [65478],
  F10: [65479],
  F11: [65480],
  F12: [65481],
  Alt_R: [65514, 65027], // Alt_R / AltGr(ISO_Level3_Shift)
  ISO_Level3_Shift: [65027],
  Control_R: [65508],
  Menu: [65383],
}

/** 配置里的 hotkey → keyval 集合；未知值回退默认（右 Alt）。 */
function resolveHotkeys(name: string): readonly number[] {
  return HOTKEY_KEYSYMS[name] ?? HOTKEY_KEYSYMS.Alt_R
}

export interface EngineOptions {
  config: Config
  template: Record<string, unknown>
}

/** org.freedesktop.IBus.Service：daemon 调用 Destroy() 销毁引擎。 */
export class ServiceIface extends Interface {
  constructor() {
    super('org.freedesktop.IBus.Service')
  }

  async Destroy(): Promise<void> {
    // 引擎对象随 daemon 生命周期管理；无需额外清理。
  }
}

export class LatticeEngineIface extends Interface {
  // org.freedesktop.IBus.Engine 属性
  FocusId = false
  ActiveSurroundingText = false
  ContentType: [number, number] = [0, 0]

  private cfg: Config
  private template: Record<string, unknown>
  private state: 'idle' | 'recording' | 'committing' = 'idle'
  private session: AsrSession | null = null
  private mic: MicCapture | null = null
  private hideTimer: ReturnType<typeof setTimeout> | null = null

  constructor(opts: EngineOptions) {
    super('org.freedesktop.IBus.Engine')
    this.cfg = opts.config
    this.template = opts.template
  }

  // ---------- D-Bus 方法（daemon 调用） ----------

  async ProcessKeyEvent(keyval: number, _keycode: number, state: number): Promise<boolean> {
    this._reloadConfig()
    const release = (state & RELEASE_MASK) !== 0
    const hotkeys = resolveHotkeys(this.cfg.hotkey)
    if (hotkeys.includes(keyval)) {
      if (release) {
        if (this.state === 'recording') void this._finish()
      } else {
        if (this.state === 'idle') this._start()
      }
      return true // 热键始终消费（不传给应用）
    }
    if (this.state === 'recording' && keyval === KEY_ESCAPE) {
      this._cancel()
      return true // 录音中消费 Esc
    }
    return false // 其余按键放行
  }

  FocusIn(): void {
    this.FocusId = true
  }

  FocusInId(_objectPath: string, _client: string): void {
    this.FocusId = true
  }

  FocusOut(): void {
    this.FocusId = false
  }

  FocusOutId(_objectPath: string): void {
    this.FocusId = false
  }

  Reset(): void {
    this._cancel()
  }

  Enable(): void {}
  Disable(): void {}
  SetSurroundingText(_text: unknown, _cursorPos: number, _anchorPos: number): void {}
  SetCursorLocation(_x: number, _y: number, _w: number, _h: number): void {}
  PageUp(): void {}
  PageDown(): void {}
  CursorUp(): void {}
  CursorDown(): void {}
  PropertyActivate(_name: string, _state: number): void {}
  PropertyShow(_name: string): void {}
  PropertyHide(_name: string): void {}
  CandidateClicked(_index: number, _button: number, _state: number): void {}
  SetCapabilities(_caps: number): void {}
  ProcessHandWritingEvent(_coordinates: number[]): void {}
  CancelHandWriting(_n: number): void {}
  PanelExtensionReceived(_event: unknown): void {}
  PanelExtensionRegisterKeys(_data: unknown): void {}

  // ---------- 信号（引擎发，daemon 转发给客户端） ----------

  CommitText(text: unknown): unknown {
    return text
  }

  UpdateAuxiliaryText(text: unknown, visible: boolean): [unknown, boolean] {
    return [text, visible]
  }

  UpdatePreeditText(text: unknown, cursorPos: number, visible: boolean, mode: number): [unknown, number, boolean, number] {
    return [text, cursorPos, visible, mode]
  }

  UpdateLookupTable(table: unknown, visible: boolean): [unknown, boolean] {
    return [table, visible]
  }

  RegisterProperties(props: unknown): unknown {
    return props
  }

  UpdateProperty(prop: unknown): unknown {
    return prop
  }

  ForwardKeyEvent(keyval: number, keycode: number, state: number): [number, number, number] {
    return [keyval, keycode, state]
  }

  PanelExtension(event: unknown): unknown {
    return event
  }

  SendMessage(message: unknown): unknown {
    return message
  }

  // ---------- 内部：录音状态机 ----------

  /**
   * 配置热更新：每次按键直接重读（实测 loadConfig ≈4.5µs，可忽略），改 provider/hotkey 立即生效。
   * 录音中不重读：否则中途改 hotkey 会导致松开旧键时认不出、无法收尾。
   */
  private _reloadConfig(): void {
    if (this.state !== 'idle') return
    const prev = this.cfg
    const next = loadConfig()
    this.cfg = next
    if (
      next.provider !== prev.provider ||
      next.hotkey !== prev.hotkey ||
      next.auto_enter !== prev.auto_enter
    ) {
      console.log(
        `[engine] config reloaded provider=${next.provider} hotkey=${next.hotkey} auto_enter=${next.auto_enter}`,
      )
    }
  }

  private _start(): void {
    // 清掉上一次「已取消/未识别」残留的隐藏计时器，避免它在新录音期间触发。
    if (this.hideTimer) {
      clearTimeout(this.hideTimer)
      this.hideTimer = null
    }
    this.state = 'recording'
    // 供应商：doubao（默认，带个人 ID 词库）/ yuanbao（无鉴权、无需配置）。
    const onResult = (text: string): void => {
      if (this.state === 'recording' || this.state === 'committing') {
        this._aux(`🎤 ${text}`, true)
      }
    }
    const s: AsrSession =
      this.cfg.provider === 'yuanbao'
        ? new YuanbaoSession({ onResult })
        : new DoubaoSession(this.cfg.doubao, this.template, { onResult })
    this.session = s
    s.start()
    const mic = new MicCapture({
      onFrame: (f) => s.feed(f),
      onEnd: (ok, err) => {
        if (!ok && this.state === 'recording') {
          console.error(`[engine] mic error: ${err}`)
          this._abort('麦克风异常')
        }
      },
    })
    this.mic = mic
    mic.start()
    this._aux('🎤 录音中…', true)
    console.log('[engine] record start')
  }

  private async _finish(): Promise<void> {
    this.state = 'committing'
    const s = this.session
    const mic = this.mic
    this.session = null
    this.mic = null
    s?.stop()
    mic?.stop()
    this._aux('🎤 识别中…', true)
    let text = ''
    if (s) {
      try {
        text = await s.wait()
      } catch {
        text = ''
      }
    }
    this.state = 'idle'
    if (text) {
      this._commit(text)
      if (this.cfg.auto_enter) this._forwardReturn()
      this._aux('', false)
      console.log(`[engine] record stop -> commit ${JSON.stringify(text)}`)
    } else {
      this._aux('未识别到语音', true)
      this._scheduleHide(1200)
      console.log('[engine] record stop -> no result')
    }
  }

  private _cancel(): void {
    if (this.state === 'idle') return
    this._teardown()
    this._aux('已取消', true)
    this._scheduleHide(1000)
    console.log('[engine] cancelled')
  }

  private _abort(msg: string): void {
    this._teardown()
    this._aux(msg, true)
    this._scheduleHide(1500)
    console.error(`[engine] aborted: ${msg}`)
  }

  private _teardown(): void {
    const s = this.session
    const mic = this.mic
    this.session = null
    this.mic = null
    s?.cancel()
    mic?.stop()
    this.state = 'idle'
  }

  private _commit(text: string): void {
    this.CommitText(ibusTextVariant(text))
  }

  private _forwardReturn(): void {
    this.ForwardKeyEvent(KEY_RETURN, 0, 0)
    this.ForwardKeyEvent(KEY_RETURN, 0, RELEASE_MASK)
  }

  private _aux(text: string, visible: boolean): void {
    this.UpdateAuxiliaryText(ibusTextVariant(text), visible)
  }

  private _scheduleHide(delay: number): void {
    if (this.hideTimer) clearTimeout(this.hideTimer)
    this.hideTimer = setTimeout(() => {
      this.hideTimer = null
      if (this.state === 'idle') this._aux('', false)
    }, delay)
  }
}

// 免装饰器成员配置（TS 7 不支持 dbus-next 的提案装饰器；configureMembers 等价）。
LatticeEngineIface.configureMembers({
  properties: {
    FocusId: { signature: 'b', access: ACCESS_READ },
    ActiveSurroundingText: { signature: 'b', access: ACCESS_READ },
    ContentType: { signature: 'uu', access: ACCESS_WRITE },
  },
  methods: {
    ProcessKeyEvent: { inSignature: 'uuu', outSignature: 'b' },
    SetCursorLocation: { inSignature: 'iiii', outSignature: '' },
    ProcessHandWritingEvent: { inSignature: 'ad', outSignature: '' },
    CancelHandWriting: { inSignature: 'u', outSignature: '' },
    SetCapabilities: { inSignature: 'u', outSignature: '' },
    PropertyActivate: { inSignature: 'su', outSignature: '' },
    PropertyShow: { inSignature: 's', outSignature: '' },
    PropertyHide: { inSignature: 's', outSignature: '' },
    CandidateClicked: { inSignature: 'uuu', outSignature: '' },
    FocusIn: { inSignature: '', outSignature: '' },
    FocusInId: { inSignature: 'ss', outSignature: '' },
    FocusOut: { inSignature: '', outSignature: '' },
    FocusOutId: { inSignature: 's', outSignature: '' },
    Reset: { inSignature: '', outSignature: '' },
    Enable: { inSignature: '', outSignature: '' },
    Disable: { inSignature: '', outSignature: '' },
    PageUp: { inSignature: '', outSignature: '' },
    PageDown: { inSignature: '', outSignature: '' },
    CursorUp: { inSignature: '', outSignature: '' },
    CursorDown: { inSignature: '', outSignature: '' },
    SetSurroundingText: { inSignature: 'vuu', outSignature: '' },
    PanelExtensionReceived: { inSignature: 'v', outSignature: '' },
    PanelExtensionRegisterKeys: { inSignature: 'v', outSignature: '' },
  },
  signals: {
    CommitText: { signature: 'v' },
    UpdatePreeditText: { signature: 'vubu' },
    UpdateAuxiliaryText: { signature: 'vb' },
    UpdateLookupTable: { signature: 'vb' },
    RegisterProperties: { signature: 'v' },
    UpdateProperty: { signature: 'v' },
    ForwardKeyEvent: { signature: 'uuu' },
    PanelExtension: { signature: 'v' },
    SendMessage: { signature: 'v' },
  },
})

ServiceIface.configureMembers({
  methods: {
    Destroy: { inSignature: '', outSignature: '' },
  },
})
