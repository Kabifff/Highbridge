// SPDX-License-Identifier: GPL-3.0-or-later
package org.highbridge.desktop

import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.*

/** Isolated to the MQTT socket. Honor explicit JSSE trust-store overrides. */
internal object BrokerTrust {
    val factory: SSLSocketFactory by lazy {
        val original = SSLSocketFactory.getDefault() as SSLSocketFactory
        if (System.getProperty("javax.net.ssl.trustStore") != null) original
        else runCatching { combined(platformRoots()) }.getOrNull() ?: original
    }

    internal fun combined(extra: List<X509Certificate>): SSLSocketFactory? {
        val cas = extra.filter { it.basicConstraints >= 0 }
        if (cas.isEmpty()) return null
        val defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        defaults.init(null as KeyStore?)
        val roots = defaults.trustManagers.filterIsInstance<X509TrustManager>().single().acceptedIssuers
        require(roots.isNotEmpty())
        val store = KeyStore.getInstance("JKS").apply { load(null, null) }
        (roots.toList() + cas).distinct().forEachIndexed { i, cert -> store.setCertificateEntry("root-$i", cert) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return SSLContext.getInstance("TLS").apply { init(null, tm.trustManagers, null) }.socketFactory
    }

    private fun platformRoots(): List<X509Certificate> {
        val os = System.getProperty("os.name")
        val type = when {
            os.startsWith("Windows") -> "Windows-ROOT"
            os.startsWith("Mac") -> "KeychainStore-ROOT"
            os.startsWith("Linux") -> {
                val bundle = listOf("/etc/ssl/certs/ca-certificates.crt", "/etc/pki/tls/certs/ca-bundle.crt",
                    "/etc/ssl/ca-bundle.pem").map(::File).firstOrNull { it.isFile } ?: return emptyList()
                return bundle.inputStream().buffered().use {
                    CertificateFactory.getInstance("X.509").generateCertificates(it).filterIsInstance<X509Certificate>()
                }
            }
            else -> return emptyList()
        }
        val store = KeyStore.getInstance(type).apply { load(null, null) }
        return store.aliases().toList().filter { store.isCertificateEntry(it) }
            .mapNotNull { store.getCertificate(it) as? X509Certificate }
    }
}
