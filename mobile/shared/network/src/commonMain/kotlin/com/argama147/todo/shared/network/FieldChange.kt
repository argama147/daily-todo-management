package com.argama147.todo.shared.network

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * PATCH で送る1項目。契約では「キーがない＝変えない」「null＝消す」なので、null だけでは表せない。
 * 項目の既定値を [Keep] にしておくと、変えない項目は JSON に出ない。
 */
@Serializable(with = FieldChangeSerializer::class)
sealed interface FieldChange<out T> {
    /** 変えない */
    data object Keep : FieldChange<Nothing>

    /** [value] に変える。null なら消す */
    data class To<out T>(val value: T) : FieldChange<T>
}

internal class FieldChangeSerializer<T>(
    private val valueSerializer: KSerializer<T>,
) : KSerializer<FieldChange<T>> {
    override val descriptor: SerialDescriptor = valueSerializer.descriptor

    override fun serialize(encoder: Encoder, value: FieldChange<T>) = when (value) {
        // 既定値の項目は書き出されないので、ふつうはここに来ない
        FieldChange.Keep -> throw SerializationException("FieldChange.Keep は既定値としてだけ使う")

        is FieldChange.To -> valueSerializer.serialize(encoder, value.value)
    }

    override fun deserialize(decoder: Decoder): FieldChange<T> =
        FieldChange.To(valueSerializer.deserialize(decoder))
}
