// react-qw 无 DOM/CSS：组件都是原生窗口，布局是 flex 子集（见 WStyle）
// 布局：顶部不放东西（按用户确认），直接两个 Tab：
//   日志 —— 服务状态行 + 最近记录 ListView（上限 100，内存态）
//   设置 —— 自动同步到剪贴板 / 开机自启动 两个开关
import { useEffect, useState } from 'react'
import { Button, CheckBox, ListView, Tab, type Column } from 'quickwin/lib/react-qw/index.js'
import { WindowStyle } from 'quickwin/constants'
import { subscribeLogs, clearLogs, type LogEntry } from './logStore.ts'
import { getAutoSync, setAutoSync, subscribeAutoSync } from './settings.ts'
import { getServiceInfo, reannounce } from './service.ts'
import { getAutoStart, setAutoStart as setAutoStartReg } from './autostart.ts'
import { getFirewallStatus, allowThroughFirewall, type FirewallStatus } from './firewall.ts'

const VISIBLE = WindowStyle.VISIBLE

function fwLabel(s: FirewallStatus | null): string {
    if (!s || !s.checked) return '防火墙：无法查询（XP / COM 不可用）'
    if (!s.firewallOn) return '防火墙：未开启（入站放行）'
    return s.allowed ? '防火墙：已放行' : '防火墙：可能拦截入站连接'
}

export function App() {
    const [logs, setLogs] = useState<LogEntry[]>([])
    const [service] = useState(getServiceInfo)
    const [autoSync, setAutoSyncState] = useState(getAutoSync)
    const [autoStart, setAutoStartState] = useState(getAutoStart)
    const [fw, setFw] = useState<FirewallStatus | null>(getFirewallStatus)
    const [fwMsg, setFwMsg] = useState('')

    useEffect(() => subscribeLogs((e) => setLogs([...e])), [])
    useEffect(() => subscribeAutoSync(setAutoSyncState), [])

    const queryFw = () => { setFw(getFirewallStatus()); setFwMsg('') }
    const onAllowFw = () => {
        const ok = allowThroughFirewall()
        if (!ok) { setFwMsg('放行请求失败（需管理员确认）'); return }
        setFwMsg('已请求放行（UAC 已弹出），确认后自动生效…')
        // UAC 确认后 netsh 建规则需 1-3s；轮询重查，最多 30s
        let tries = 0
        const poll = () => {
            const s = getFirewallStatus()
            if (s && s.allowed) { setFw(s); setFwMsg(''); return }
            if (++tries < 15) setTimeout(poll, 2000)
            else setFwMsg('未检测到放行，请检查 UAC 是否已确认')
        }
        setTimeout(poll, 2000)
    }

    const columns: Column<LogEntry>[] = [
        { name: '时间', dataIndex: 'time', width: 70 },
        { name: '方向', dataIndex: 'dir', width: 46, align: 'center' },
        { name: '来源', dataIndex: 'from', width: 130 },
        { name: '内容', dataIndex: 'content' },
    ]

    const logTab = (
        <w type="STATIC" ws={VISIBLE}
            style={{ flexDirection: 'column', gap: 8, padding: 12, flexGrow: 1, alignItems: 'stretch' }}>
            <w type="STATIC" ws={VISIBLE}
                style={{ flexDirection: 'row', gap: 8, alignItems: 'center', justifyContent: 'space-between' }}>
                <w type="STATIC" ws={VISIBLE}
                    style={{ flexDirection: 'column', gap: 2, flexGrow: 1 }}>
                    <w type="STATIC" ws={VISIBLE} style={{ flexGrow: 1 }}
                        text={`服务${service.running ? '运行中' : '已停止'} · ${service.addr} · mDNS${service.mdns ? '✓' : '✗'}`} />
                    {service.logPath && (
                        <w type="STATIC" ws={VISIBLE} style={{ flexGrow: 1 }}
                            text={`日志：${service.logPath}`} />
                    )}
                </w>
                <Button onClick={() => reannounce()}>重新广播</Button>
                <Button onClick={() => clearLogs()} disabled={logs.length === 0}>清空</Button>
            </w>
            {logs.length === 0
                ? <w type="STATIC" ws={VISIBLE} text="暂无记录。收到剪贴板同步请求后会显示在这里。"
                    style={{ flexGrow: 1 }} />
                : <ListView style={{ flexGrow: 1 }} columns={columns} data={logs} />}
        </w>
    )

    const settingsTab = (
        <w type="STATIC" ws={VISIBLE}
            style={{ flexDirection: 'column', gap: 6, padding: 12, flexGrow: 1, alignItems: 'stretch' }}>
            <CheckBox label="自动同步到剪贴板" checked={autoSync} onChange={(v) => setAutoSync(v)} />
            <w type="STATIC" ws={VISIBLE} text="开启后，收到手机端同步请求时自动把内容复制到系统剪贴板。" />
            <CheckBox label="开机自启动" checked={autoStart}
                onChange={(v) => { setAutoStartState(v); setAutoStartReg(v) }} />
            <w type="STATIC" ws={VISIBLE} text="开启后，登录 Windows 时自动启动本程序（写入启动项）。" />
            <w type="STATIC" ws={VISIBLE}
                style={{ flexDirection: 'row', gap: 8, alignItems: 'center', justifyContent: 'space-between' }}>
                <w type="STATIC" ws={VISIBLE} text={fwLabel(fw)} />
                <Button onClick={queryFw}>重新查询</Button>
            </w>
            {fw && fw.checked && fw.firewallOn && !fw.allowed && (
                <Button onClick={onAllowFw}>放行入站（需管理员确认）</Button>
            )}
            {fwMsg !== '' && <w type="STATIC" ws={VISIBLE} text={fwMsg} />}
        </w>
    )

    return (
        <w type="STATIC" ws={VISIBLE} style={{ flexDirection: 'column', flexGrow: 1 }}>
            <Tab tabs={[
                { title: '日志', content: logTab },
                { title: '设置', content: settingsTab },
            ]} style={{ flexGrow: 1 }} />
        </w>
    )
}
