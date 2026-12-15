# 元宝网页版语音 ASR 协议（实测抓包）

> 抓取时间：2026-12-14；抓取方式：CDP 网络域 + 登录态（`用户b076`，uin=`de5ed60af11f4892a01994a46fe2b076`）。
> 状态：**已确认可用**（真实录音「你好。」完整走通 asr.started→result→done）。

## 1. WS 端点

```
wss://wss-stream.yuanbao.tencent.com/ws/audio/asr?voice_id=<uuid>&X-Instance-ID=5&X-Source=web&X-Sessionid=<uin>_<n>_<ts_ms>_<k>
```

| 参数 | 说明 |
|---|---|
| `voice_id` | 客户端每次会话生成的 UUID（新随机） |
| `X-Instance-ID` | 固定 `5` |
| `X-Source` | 固定 `web` |
| `X-Sessionid` | `<uin>_<n>_<ts>_<k>`；`uin`=登录用户 id（如 `de5ed60af11f4892a01994a46fe2b076`），`n/k` 为计数，`ts` 为毫秒时间戳 |

**鉴权**：URL 无 token，**实测无需 cookie / 无需有效 uin**——无 cookie 隔离上下文 + 伪造 `X-Sessionid`（`bogus_uin_1234567890`）仍返回 `asr.started`。当前为**开放端点**（未鉴权）。⚠️ 但也意味着：未公开的私有协议，随时可能收紧/变更；且 `enable_audio_archive` 会上传存音频（隐私/ToS 需注意）。

## 2. 客户端 → 服务端

开始（文本 JSON 帧）：
```json
{"voice_id":"<uuid>","model_type":"1001","event":"asr.start","session_id":"0Ss2lcju4SO","enable_audio_archive":true}
```
- `model_type`：`1001`（ASR 模型）
- `session_id`：客户端短随机串（base62，约 10 位；两次录制相同，疑为会话级常量）
- `enable_audio_archive`：`true`（服务端存音频，返回 `audio_cos_key`）；实测 `false` **同样被接受**（无归档，隐私友好）。

音频（**二进制帧** PCM，**16kHz 16bit 单声道**，帧长**不固定**——实测 682B/912B 均有，服务端收任意分片；`640B`（20ms）分片实测被接受）：
- 按住期间**实时节奏**发送 PCM 分片（640B/20ms，一次性突发会导致识别错乱/重复）。
- **结束必须发 `asr.end` 帧**（否则服务端回 `{"code":1009,"message":"asr_voice_timeout"}` 而非 `asr.done`）：
  `{"voice_id":"<uuid>","event":"asr.end","session_id":"<同 asr.start>"}`
- 端到端已用真实合成中文语音验证：`asr.start→PCM→asr.end→asr.result×6→asr.costs→asr.done`，final 文本正确。

## 3. 服务端 → 客户端（均为文本 JSON）

`asr.started`（握手确认）：
```json
{"message":"success","voice_id":"<uuid>","message_id":"<uuid>","event":"asr.started","result":{"audio_cos_key":"<uin>_<uin>_<n>_<ts>_<k>"}}
```

`asr.result`（流式中间/片段结果，多次）：
```json
{"message":"success","voice_id":"<uuid>","message_id":"<uuid>","event":"asr.result","result":{"text":"你"/"你好"/"你好。","sentences":[...]}}
```

`asr.costs`（统计，`asr.done` 前一次）：
```json
{"event":"asr.costs","result":{"costs":[{"event":"asr.serv...","..."}]}}
```

`asr.done`（最终）：
```json
{"event":"asr.done","result":{"text":"你好。","sentences":[{"..."}]}}
```

## 4. 实测关键点

- 语音入口：元宝网页输入工具条**最右纯图标按钮**（`aria-label="Voice Input"`，按住说话）。
- 录音可正常识别（用户说「你好。」→ 逐字上屏：你→你好→你好。→ done）。
- **对 Android IME 的制约**：需要已登录元宝网页会话（cookie+uin）。手机端无法凭空获得——要么用户登录元宝并导出会话，要么不可用。比豆包（`session.json` 配置，token 可控）更不可移植。

## 5. 实测结论（已确认）

- **鉴权**：无。无需 cookie / 有效 uin / 任何配置（伪造 uin + 无 cookie → `asr.started`）。手机端可直接用。
- **音频**：16kHz 16bit 单声道 PCM；分片不固定（682B/912B 实测，`640B` 也接受）→ 客户端任意分片。
- **归档**：`enable_audio_archive:false` 被接受（不存音频）。
- **停止**：发完音频**必须发 `asr.end` 帧**（`{"voice_id","event":"asr.end","session_id"}`），随后服务端回 `asr.costs`+`asr.done`；否则回 `code 1009 asr_voice_timeout`（无 done）。真实中文语音端到端验证通过。
- **端到端**：✅ 自建 WS（无 cookie）+ `asr.start(archive:false)` + 640B/20ms PCM 流式 + `asr.end` → `asr.result`×6（流式）+ `asr.done`，final=`"你好，今天天气很好。"`（espeak-ng 合成中文，识别正确）。
- **⚠️ 风险**：私有开放端点，随时可能收紧/变更/加鉴权/限流；第三方使用涉及 ToS；仅适合作**兜底**。

## 6. 实现要点（对 Android IME）

1. `voice_id`=随机 UUID；`X-Sessionid`=任意串（建议 `<伪uin>_60_<ts>_1`）。
2. 连 `wss://wss-stream.yuanbao.tencent.com/ws/audio/asr?voice_id=…&X-Instance-ID=5&X-Source=web&X-Sessionid=…`。
3. 发 `{"voice_id","model_type":"1001","event":"asr.start","session_id":"<随机10位base62>","enable_audio_archive":false}`。
4. 流式发 16k/16bit PCM（可复用豆包 640B/20ms 分片），**实时节奏**发送（勿一次性突发）。
5. 结束：发 `asr.end` 帧 → 读 `asr.result`（流式）累积，`asr.done.text` 为最终整句。
6. 错误/超时：`asr_voice_timeout`(1009)/WS 异常 → 报错回退。
