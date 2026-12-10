// IBusText 的 D-Bus 序列化（与 libibus ibus_serializable_serialize_object 对齐）。
// IBusText 元组签名 (sa{sv}sv)：type_name / attachments / text / attrs(variant)。
// attrs 是 IBusAttrList 元组 (sa{sv}av)：type_name / attachments / attr 数组。
// 引擎发 CommitText/UpdateAuxiliaryText 信号时用，daemon 端经 ibus_text_deserialize 还原。
import * as dbus from 'dbus-next'

const { Variant } = dbus

type VariantT = dbus.Variant<unknown>

/** 空属性列表（IBusAttrList：无 attachments、无 attr）。 */
function emptyAttrs(): VariantT {
  return new Variant('(sa{sv}av)', ['IBusAttrList', {}, []])
}

/** 构造一个可发给 daemon 的 IBusText variant（type 'v' 位置用）。 */
export function ibusTextVariant(text: string): VariantT {
  return new Variant('(sa{sv}sv)', ['IBusText', {}, text, emptyAttrs()])
}
