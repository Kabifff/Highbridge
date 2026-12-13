// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
package javax.crypto.spec

class SecretKeySpec(key: ByteArray, private val algorithm: String) : javax.crypto.Key {
    private val bytes = key.copyOf()
    override fun getEncoded(): ByteArray = bytes.copyOf()
    override fun getAlgorithm(): String = algorithm
}
