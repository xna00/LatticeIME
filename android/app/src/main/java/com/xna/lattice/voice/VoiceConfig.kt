// VoiceConfig.kt — 豆包语音（网页内部接口）配置：内联 StartSession 模板
//   （原 assets/voice/session.json，无个人标识；个人标识运行时用随机 ID 覆盖）。
//   实测（2026-12）：device_id/web_id/tea_uuid（19位）+ chat.uid/extra.uid（16位）服务端均不校验真实性，
//   故默认全部本地随机生成并持久化（VoiceIds），内联模板不含个人标识（可入库）。
//   本地覆盖（可选，不入库也不进 apk）：外部私有目录 voice_ids.json（adb push 写入）——
//   服务端按 uid+device_id+conversation_id 查该对话历史当热词/上下文，填上这组值即可继承个人词库。
//   字段/端点参照 ../doubao-asr/private/research/doubao-asr-protocol.md。
package com.xna.lattice.voice

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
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

        /** 豆包语音鉴权/命名空间（DoubaoClient 与 WS URL 共用同一份，勿改其一）。 */
        const val APPKEY = "GOqQpfo1fO7slHv8"
        const val NS = "VoiceGenie"

        /** StartSession 模板（原 assets/voice/session.json，无个人标识，可入库）。 */
        private const val SESSION_TEMPLATE = """
{
  "business": 1,
  "enable_audio_input": true,
  "query_mode": 2,
  "interrupt_type": 0,
  "request_type": 3,
  "chat": {
    "bot_id": "7234781073513644036",
    "message_id": "",
    "uid": "",
    "conversation_id": "local_1072451831971922",
    "is_conf_fetched": false,
    "is_dora_onboarding": false,
    "new_conversation": false,
    "question_id": ""
  },
  "asr": {
    "extra": {
      "use_bigasr_audio_emb": true,
      "enable_shot_audio_without_vad": true,
      "enable_asr_twopass": true,
      "minor_model": "bigasr-acllm-release-grpc-mlg-0",
      "nonstream_model": "bigasr-acllm-release-grpc-main",
      "asr_post_process_task_type": "chinese_switch_english_june_asr_post_process_model",
      "send_mq": false,
      "new_arch": true,
      "no_peak_skip_decoder": false,
      "nonstream_asr_timeout_ms": 8000,
      "bigasr_config": {
        "max_vad_accumulate_duration_ms": 15000,
        "regex_replace_key": "bigasr",
        "vad_config": {
          "model": "v2",
          "voice_max_seconds": 5
        },
        "enable_context_hotword": true
      },
      "force_to_speech_ms": 10000,
      "enable_regex_sdk": true,
      "ilme_weight": 0.1,
      "reset_voice_max_seconds": 20,
      "correction_map_key": "ocean",
      "enable_text_format": true,
      "enable_reset_params": true,
      "recv_bigasr_head_timeout": 10000,
      "begin_smooth_window_ms": 500,
      "stream_model": "bigasr-acllm-release-streaming-grpc-4",
      "del_uw_words": true,
      "hotword_extractor_config": {
        "douyin_extractor": {
          "version": -1
        },
        "qishui_extractor": {
          "version": -1
        },
        "toutiao_extractor": {
          "version": -1
        }
      },
      "local_message_id": "bad21860-ee63-11f1-bc2a-e5462373dfbe",
      "asr_context": {},
      "botid_config": {
        "7512709850661421097": {
          "model": "bigasr-acllm-release-grpc-multilingual",
          "extra": {
            "asr_text_post_process_type": "stream_post_process",
            "minor_model": "bigasr-acllm-release-grpc-mlg-0",
            "enable_asr_twopass": false
          }
        }
      },
      "lm_weight": 0.2,
      "asr_post_process_third_party_config_key": "flow",
      "begin_smooth_voice_proportion": 0.5,
      "enable_function_call": false,
      "vad_namespace": "VAD_V3",
      "asr_intervention_word": "76",
      "enable_trim_punctuation": true,
      "regex_replace_key": "ocean",
      "use_bigasr_itn": true,
      "sa_session_config": {
        "session_config": {
          "show_language": true,
          "show_utterances": true,
          "additional_params": {
            "req": {
              "workflow": "audio_in,resample,vad,fe,decode,itn,ddc,punc"
            },
            "params": {
              "max_indefinite_utterance": 1
            }
          },
          "hotwords": "",
          "nbest": 1
        }
      },
      "no_repeat_ngram_size": 6,
      "use_bigasr_punc": true,
      "extra_peaks_at_final": 3,
      "force_finish": false,
      "recv_req_timeout": 12000,
      "enable_context_hotword": false,
      "enable_vad_timeout_break": false,
      "dumpRate": 0,
      "voice_max_seconds": 25,
      "end_smooth_silence_proportion": 0.9,
      "check_audio_tag": 0,
      "end_smooth_window_ms": 800,
      "enable_text_post_process": true,
      "asr_text_post_process_type": "last_post_process"
    },
    "model": "bigasr-acllm-release-grpc-main",
    "adaptation_phrase_set_id": "422bed22-a3ef-48ff-b901-97b15cc30238",
    "enable_vad": true,
    "enable_punctuation": true,
    "lang": "zh",
    "audio_info": {
      "channel": 1,
      "format": "pcm",
      "sample_rate": 16000
    },
    "enable_disfluency": true,
    "enable_itn": true,
    "hot_word_version": 3,
    "audio_src": 1
  },
  "tts": {
    "audio_config": null,
    "extra": null
  },
  "extra": {
    "task_mode": "chat",
    "did": "",
    "sub_conv_source_message": "",
    "dump_rate": 1,
    "enable_im_poi_report": true,
    "disable_markdown_filter": true,
    "enable_asr_audio_context": false,
    "enable_section_report": true,
    "app_version": 20800,
    "sub_conv_firstmet_type": "",
    "enable_image_asr_ctx": true,
    "enable_card_simple_report": true,
    "enable_text_simple_report": true,
    "enable_rt_poi_report": false,
    "send_mq": true,
    "first_party_app_audio_asr_info": {
      "bot_id": "7234781073513644036",
      "message_id": ""
    },
    "is_server_error_retry": false,
    "os": "Linux",
    "enable_modify_pairs_im_report": true,
    "enable_box_input_asr": false,
    "uid": ""
  },
  "_web_id": ""
}"""

        /** 本地覆盖文件（应用专属外部目录，adb push 写入；不存在则空）。 */
        private fun loadOverride(context: Context): JSONObject? = runCatching {
            val f = File(context.getExternalFilesDir(null), "voice_ids.json")
            if (f.exists()) JSONObject(f.readText()) else null
        }.getOrNull()

        /** 加载内联模板 + 覆盖 ID；解析失败返回 null。 */
        fun load(context: Context): VoiceConfig? = try {
            val ov = loadOverride(context)
            val ids = VoiceIds.get(context, ov)
            val session = JSONObject(SESSION_TEMPLATE)
            // 个人标识覆盖（随机或本地覆盖文件）。
            session.put("_web_id", ids.webId)
            session.getJSONObject("extra").put("did", ids.deviceId).put("uid", ids.uid)
            session.getJSONObject("chat").put("uid", ids.uid)
            // 对话 id 决定服务端查哪段历史当上下文；覆盖文件给了就用它。
            ov?.optString("conversation_id")?.takeIf { it.isNotBlank() }?.let {
                session.getJSONObject("chat").put("conversation_id", it)
            }
            Log.d(
                "voice",
                "cfg src=${if (ov == null) "random" else "override"}" +
                    " conv=${session.getJSONObject("chat").optString("conversation_id")}" +
                    " uid=…${ids.uid.takeLast(4)} did=…${ids.deviceId.takeLast(4)}",
            )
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

        /** 读取 ID：本地覆盖（ov，需 did+uid）优先，否则读持久化随机值；首次随机并保存。 */
        fun get(context: Context, ov: JSONObject? = null): VoiceIds {
            val od = ov?.optString("did")?.takeIf { it.isNotBlank() }
            val ou = ov?.optString("uid")?.takeIf { it.isNotBlank() }
            if (od != null && ou != null) {
                val ow = ov.optString("web_id").takeIf { it.isNotBlank() } ?: od
                return VoiceIds(od, ow, ou)
            }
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
