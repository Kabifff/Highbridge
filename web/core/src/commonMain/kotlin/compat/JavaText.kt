// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package java.text

/**
 * Enough of java.text.Normalizer for searching without accents: NFD splits the accented Latin letters into their
 * base letter and a combining mark (shown here as U+0301 whatever the accent), which a search then strips.
 * Other text, and the composed forms, come back unchanged.
 */
object Normalizer {
    enum class Form { NFD, NFC, NFKD, NFKC }

    private const val ACCENTED = "ÀÁÂÃÄÅÇÈÉÊËÌÍÎÏÑÒÓÔÕÖÙÚÛÜÝàáâãäåçèéêëìíîïñòóôõöùúûüýÿĀāĂăĄąĆćĈĉĊċČčĎďĒēĔĕĖėĘęĚěĜĝĞğĠġĢģĤĥĨĩĪīĬĭĮįİĴĵĶķĹĺĻļĽľŃńŅņŇňŌōŎŏŐőŔŕŖŗŘřŚśŜŝŞşŠšŢţŤťŨũŪūŬŭŮůŰűŲųŴŵŶŷŸŹźŻżŽž"
    private const val BASE = "AAAAAACEEEEIIIINOOOOOUUUUYaaaaaaceeeeiiiinooooouuuuyyAaAaAaCcCcCcCcDdEeEeEeEeEeGgGgGgGgHhIiIiIiIiIJjKkLlLlLlNnNnNnOoOoOoRrRrRrSsSsSsSsTtTtUuUuUuUuUuUuWwYyYZzZzZz"

    fun normalize(src: CharSequence, form: Form): String {
        if (form != Form.NFD && form != Form.NFKD) return src.toString()
        val sb = StringBuilder(src.length + 8)
        for (c in src) {
            val i = ACCENTED.indexOf(c)
            if (i < 0) sb.append(c) else sb.append(BASE[i]).append('\u0301')
        }
        return sb.toString()
    }

    fun isNormalized(src: CharSequence, form: Form): Boolean = normalize(src, form) == src.toString()
}
