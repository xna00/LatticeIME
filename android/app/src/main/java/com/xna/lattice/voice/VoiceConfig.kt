// VoiceConfig.kt — 豆包语音（网页内部接口）配置：assets/voice/session.json 模板 + 运行时随机 ID。
//   实测（2026-12）：device_id/web_id/tea_uuid（19位）+ chat.uid/extra.uid（16位）服务端均不校验真实性，
//   故全部本地随机生成并持久化（VoiceIds），assets 模板不含个人标识（可共享/入库）。
//   字段/端点参照 ../doubao-asr/private/research/doubao-asr-protocol.md。
package com.xna.lattice.voice

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID
import kotlin.random.Random

/** 豆包网页版语音（sami / VoiceGenie 内部接口）连接配置。 */
class VoiceConfig private constructor(
    /** WebSocket 连接地址（含随机 device_id/web_id 等鉴权参数）。 */
    val wsUrl: String,
    /** StartSession 的 JSON payload（个人标识已用随机 ID 覆盖；local_message_id 每次会话由客户端替换）。 */
    val sessionJson: String,
) {
    companion object {
        private const val WS_BASE = "wss://frontier-audio-web-ws.doubao.com/api/v2/sami/voicegenie"
        private const val APPKEY = "GOqQpfo1fO7slHv8"
        private const val NS = "VoiceGenie"

        /** 从 assets 模板加载配置 + 随机 ID 覆盖个人字段；返回 null = 缺少 voice/session.json。 */
        fun load(context: Context): VoiceConfig? = try {
            val text = context.assets.open("voice/session.json").bufferedReader().use { it.readText() }
            val ids = VoiceIds.get(context)
            val session = JSONObject(text)
            // 个人标识覆盖为随机 ID（服务端不校验真实性，实测随机可识别）。
            session.put("_web_id", ids.webId)
            session.getJSONObject("extra").put("did", ids.deviceId).put("uid", ids.uid)
            session.getJSONObject("chat").put("uid", ids.uid)
            val url = "$WS_BASE?api_app_key=$APPKEY&namespace=$NS" +
                "&version_code=20800&language=zh&device_platform=web&doubao_device_platform=web" +
                "&pkg_type=release_version&pc_version=3.48.1&doubao_pc_version=3.48.1" +
                "&region=CN&sys_region=CN&samantha_web=1&use-olympus-account=1" +
                "&aid=497858&real_aid=497858" +
                "&device_id=${enc(ids.deviceId)}&web_id=${enc(ids.webId)}&tea_uuid=${enc(ids.webId)}" +
                "&web_platform=browser&web_tab_id=${UUID.randomUUID()}"
            VoiceConfig(url, session.toString())
        } catch (_: Exception) {
            null
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    }
}

/** 随机设备/会话标识（持久化，保持「同一设备」一致）：device_id/web_id 19位、uid 16位数字字符串。
 *  服务端只校验 device_id 非 0，不校验真实存在（实测随机 ID 可识别），故本地生成即可，无需抓包。 */
data class VoiceIds(val deviceId: String, val webId: String, val uid: String) {
    companion object {
        private const val PREF = "voice_ids"

        /** 读取持久化 ID；首次生成随机并保存，后续复用同一组。 */
        fun get(context: Context): VoiceIds {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val did = p.getString("device_id", null)
            val wid = p.getString("web_id", null)
            val uid = p.getString("uid", null)
            if (did != null && wid != null && uid != null) return VoiceIds(did, wid, uid)
            val ids = VoiceIds(randDigits(1000000000000000000L, Long.MAX_VALUE), // 1e18~9.2e18（19位）
                randDigits(1000000000000000000L, Long.MAX_VALUE),
                randDigits(1000000000000000L, 10000000000000000L)) // 1e15~1e16（16位）
            p.edit().putString("device_id", ids.deviceId).putString("web_id", ids.webId).putString("uid", ids.uid).apply()
            return ids
        }

        /** 生成 [min, max) 区间的随机正整数并转字符串。 */
        private fun randDigits(min: Long, max: Long): String =
            (min + (Random.nextDouble() * (max - min))).toLong().toString()
    }
}
