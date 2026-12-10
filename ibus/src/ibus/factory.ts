// org.freedesktop.IBus.Factory 服务：daemon 调 CreateEngine(name) 时创建引擎对象并导出。
import * as dbus from 'dbus-next'
import type { Config } from '../config.ts'
import { LatticeEngineIface, ServiceIface } from './engine.ts'

const { Interface } = dbus.interface

export class LatticeFactoryIface extends Interface {
  private bus: dbus.MessageBus
  private cfg: Config
  private template: Record<string, unknown>
  private count = 0

  constructor(bus: dbus.MessageBus, cfg: Config, template: Record<string, unknown>) {
    super('org.freedesktop.IBus.Factory')
    this.bus = bus
    this.cfg = cfg
    this.template = template
  }

  async CreateEngine(name: string): Promise<string> {
    this.count++
    const path = `/org/freedesktop/IBus/Engine/${name}/${this.count}`
    this.bus.export(path, new LatticeEngineIface({ config: this.cfg, template: this.template }))
    this.bus.export(path, new ServiceIface())
    console.log(`[factory] createEngine ${name} -> ${path}`)
    return path
  }
}

LatticeFactoryIface.configureMembers({
  methods: {
    CreateEngine: { inSignature: 's', outSignature: 'o' },
  },
})
