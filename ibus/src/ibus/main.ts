// 晶格语音 IBus 引擎主入口（dbus-next 版）。
// 由 launcher（~/.local/libexec/ibus-engine-lattice）启动：连接 ibus-daemon 私有总线、
// 请求 org.lattice.IBus.Lattice 名、导出 Factory 服务。
//
// node-gtk 的 vfunc 桥接在 IBus Service 的 D-Bus vtable 调用下 segfault（硬限制），
// 故改用 dbus-next 纯 JS 实现 D-Bus 服务（Factory + Engine 接口全手写）。
import * as dbus from 'dbus-next'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { loadConfig } from '../config.ts'
import { isRecord } from '../util.ts'
import { LatticeFactoryIface } from './factory.ts'
import { ServiceIface } from './engine.ts'

const NAME = 'org.lattice.IBus.Lattice'
const FACTORY_PATH = '/org/freedesktop/IBus/Factory'
// RequestName 标志位：4 = DBUS_NAME_FLAG_DO_NOT_QUEUE（拿不到就返回 EXISTS，不排队）。
const NAME_FLAG_DO_NOT_QUEUE = 4
const NAME_RETRY_COUNT = 30
const NAME_RETRY_MS = 100

// ibus-daemon 不导出 IBUS_ADDRESS（子进程继承不到），引擎需自行获取私有总线地址。
// 优先环境变量，否则 `ibus address`（读 registry，实测 ~5ms）。
function ibusAddress(): string {
  const env = process.env.IBUS_ADDRESS
  if (env && env.startsWith('unix:')) return env
  try {
    return execFileSync('ibus', ['address'], { encoding: 'utf8' }).trim()
  } catch {
    throw new Error('无法获取 IBus 总线地址（IBUS_ADDRESS 未设置且 ibus address 失败）')
  }
}

// session_template.json 在应用目录（launcher 设 LATTICE_DATA_DIR，否则 cwd）。
function loadTemplate(): Record<string, unknown> {
  const base = process.env.LATTICE_DATA_DIR ?? process.cwd()
  const raw = readFileSync(join(base, 'session_template.json'), 'utf8')
  const j: unknown = JSON.parse(raw)
  if (!isRecord(j)) throw new Error('session_template.json 不是对象')
  return j
}

// 获取服务名（components XML 的 <name> 即 ibus-daemon 查找引擎用的服务名，必须归本进程所有）。
// 用 DO_NOT_QUEUE：排队但未持名的实例会与 daemon 的 proxy 错配（daemon 认为引擎在，按键无响应），
// 且旧实例的「排队待接管」状态实测会把名字卡成无主幽灵条目，只能 ibus restart 才能恢复。
// 旧实例退出的瞬态（名字尚未释放）用有限重试覆盖。
async function acquireName(bus: dbus.MessageBus): Promise<number> {
  let ret = 0
  for (let i = 0; i < NAME_RETRY_COUNT; i++) {
    ret = await bus.requestName(NAME, NAME_FLAG_DO_NOT_QUEUE)
    if (ret !== 3) return ret // 1=PRIMARY_OWNER；其余非 EXISTS 不必重试
    await new Promise<void>((resolve) => setTimeout(resolve, NAME_RETRY_MS))
  }
  return ret
}

async function main(): Promise<void> {
  const bus = dbus.sessionBus({ busAddress: ibusAddress() })

  const cfg = loadConfig()
  const template = loadTemplate()

  // 先导出 Factory 再请求名：daemon 看到 name 出现时 Factory 必须已可 introspect，
  // 否则会缓存一个无 CreateEngine 的空 proxy（UnknownMethod）。
  const factory = new LatticeFactoryIface(bus, cfg, template)
  bus.export(FACTORY_PATH, factory)
  bus.export(FACTORY_PATH, new ServiceIface())

  const ret = await acquireName(bus)
  if (ret !== 1) {
    // 3=EXISTS 说明另有实例（或总线里的幽灵条目）持名，此时继续运行毫无意义：
    // daemon 按服务名查找引擎，拿不到名字 = 按键不会转发过来。
    console.error(`[main] 无法持有 ${NAME}（ret=${ret}），退出；若长期被占请 ibus restart`)
    process.exit(1)
  }
  console.log(`[main] lattice engine started, requestName=${ret}`)
  console.log('[main] factory exported')

  // 进程保活：dbus 连接是活跃 handle；daemon 断开时连接关闭、进程自然退出。
}

main().catch((e) => {
  console.error('[main] fatal:', e instanceof Error ? e.message : String(e))
  process.exit(1)
})
