// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package org.highbridge.web.link

import kotlinx.coroutines.await
import kotlin.js.Promise

/** A browser API refused or failed: [name] is the DOMException name ("NotFoundError", "SecurityError" …). */
class WebApiException(val name: String, message: String) : Exception(message) {
    /** The person closed the browser's device picker without choosing. */
    val cancelled: Boolean get() = name == "NotFoundError" && message.orEmpty().contains("select", ignoreCase = true) ||
        name == "AbortError" || message.orEmpty().contains("cancelled", ignoreCase = true)
}

private fun settle(p: Promise<JsAny?>): Promise<JsAny> =
    js("p.then(v => ({ ok: true, v: v }), e => ({ ok: false, name: (e && e.name) || 'Error', msg: String((e && e.message) || e) }))")
private fun settledOk(r: JsAny): Boolean = js("r.ok")
private fun settledValue(r: JsAny): JsAny? = js("r.v === undefined ? null : r.v")
private fun settledName(r: JsAny): String = js("r.name")
private fun settledMessage(r: JsAny): String = js("r.msg")

/** Awaits a browser promise, turning a rejection into a [WebApiException] that keeps the DOMException's name. */
suspend fun Promise<JsAny?>.awaitJs(): JsAny? {
    val r = settle(this).await<JsAny>()
    if (settledOk(r)) return settledValue(r)
    throw WebApiException(settledName(r), settledMessage(r))
}

private fun u8Length(a: JsAny): Int = js("a.byteLength")
private fun u8At(a: JsAny, i: Int): Int = js("a[i]")
private fun newU8(n: Int): JsAny = js("new Uint8Array(n)")
private fun u8Put(a: JsAny, i: Int, v: Int): Unit = js("{ a[i] = v; }")
/** A DataView or ArrayBuffer (Web Bluetooth values) as a Uint8Array over the same bytes. */
private fun bytesOf(v: JsAny): JsAny = js("(v instanceof Uint8Array) ? v : (ArrayBuffer.isView(v) ? new Uint8Array(v.buffer, v.byteOffset, v.byteLength) : new Uint8Array(v))")

/** Uint8Array, DataView or ArrayBuffer → ByteArray. */
fun JsAny.toByteArray(): ByteArray {
    val u = bytesOf(this)
    val n = u8Length(u)
    return ByteArray(n) { u8At(u, it).toByte() }
}

fun ByteArray.toUint8Array(): JsAny {
    val a = newU8(size)
    for (i in indices) u8Put(a, i, this[i].toInt() and 0xFF)
    return a
}
