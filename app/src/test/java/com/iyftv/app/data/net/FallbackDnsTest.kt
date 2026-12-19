package com.iyftv.app.data.net

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class FallbackDnsTest {
    private val v4 = InetAddress.getByName("104.18.18.86")
    private val v6 = InetAddress.getByName("2606:4700::6812:1256")

    private class Counting(val answer: (String) -> List<InetAddress>) : Dns {
        var calls = 0
        override fun lookup(hostname: String): List<InetAddress> { calls++; return answer(hostname) }
    }

    private val fails = { h: String -> throw UnknownHostException("no $h") }

    @Test fun usesDeviceResolverWhenItAnswers() {
        val pub = Counting { listOf(v4) }
        val dns = FallbackDns(Counting { listOf(v6, v4) }, listOf(pub))
        assertEquals(listOf(v4, v6), dns.lookup("www.kubb.tv"))
        assertEquals(0, pub.calls)
    }

    @Test fun fallsBackToPublicDnsAndRemembers() {
        val device = Counting(fails)
        val dns = FallbackDns(device, listOf(Counting(fails), Counting { listOf(v4) }))
        assertEquals(listOf(v4), dns.lookup("m10.kubb.tv"))
        assertEquals(listOf(v4), dns.lookup("m10.kubb.tv"))
        assertEquals(1, device.calls)
    }

    @Test fun reportsEveryFailure() {
        val dns = FallbackDns(Counting(fails), listOf(Counting(fails)))
        val e = assertThrows(UnknownHostException::class.java) { dns.lookup("m10.kubb.tv") }
        assert(e.message!!.contains("device") && e.message!!.contains("public DNS 1")) { e.message!! }
    }
}
