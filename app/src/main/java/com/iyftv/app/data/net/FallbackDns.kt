package com.iyftv.app.data.net

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Looks host names up with the device's own resolver first and, when that finds nothing,
 * asks public DNS (Cloudflare, then Google) over HTTPS.
 *
 * Some home networks and ISPs answer "no such host" for one of the site's host names (on J's
 * TV in December 2026: m10.kubb.tv, the API, while www.kubb.tv resolved), although public DNS
 * has it. IPv4 addresses come first: stream links are tied to the IP that asked for them, so the
 * API call and the video requests should leave from the same address on dual-stack networks.
 */
class FallbackDns(
    private val primary: Dns,
    private val fallbacks: List<Dns>,
) : Dns {

    /** Hosts the device's resolver failed on, so later lookups go straight to the fallbacks. */
    private val systemFails = ConcurrentHashMap.newKeySet<String>()

    /** Whether the device's own resolver could not find [hostname] but public DNS could. */
    fun deviceCannotResolve(hostname: String) = hostname in systemFails

    override fun lookup(hostname: String): List<InetAddress> {
        val first = if (hostname in systemFails) null else runCatching { primary.lookup(hostname) }
        first?.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return ipv4First(it) }
        val errors = listOfNotNull(first?.exceptionOrNull()?.let { "device: ${it.message}" }).toMutableList()
        for ((i, dns) in fallbacks.withIndex()) {
            val found = runCatching { dns.lookup(hostname) }
                .onFailure { errors += "public DNS ${i + 1}: ${it.message}" }
                .getOrNull()
            if (!found.isNullOrEmpty()) {
                if (first != null) systemFails += hostname
                return ipv4First(found)
            }
        }
        // The device may have recovered; give it another chance next time.
        systemFails -= hostname
        throw UnknownHostException("Unable to resolve host \"$hostname\" (${errors.joinToString("; ")})")
    }

    private fun ipv4First(list: List<InetAddress>) = list.sortedBy { if (it is Inet4Address) 0 else 1 }

    companion object {
        /** The device's resolver, then Cloudflare's and Google's DNS over HTTPS, reached by IP address. */
        fun create(): FallbackDns {
            val bootstrap = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            fun doh(url: String, vararg ips: String) = DnsOverHttps.Builder()
                .client(bootstrap)
                .url(url.toHttpUrl())
                .bootstrapDnsHosts(ips.map { InetAddress.getByName(it) })
                .includeIPv6(true)
                .build()
            return FallbackDns(
                Dns.SYSTEM,
                listOf(
                    doh("https://cloudflare-dns.com/dns-query", "1.1.1.1", "1.0.0.1"),
                    doh("https://dns.google/dns-query", "8.8.8.8", "8.8.4.4"),
                ),
            )
        }
    }
}
