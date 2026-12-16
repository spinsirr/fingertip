package dev.fingertip.data

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TailnetTest {
    @Test fun requiresOneMagicDnsSuffix() {
        Tailnet.checkDomain("test.ts.net localdomain")
        Tailnet.checkDomain("TEST.ts.net.")
        for (wrong in listOf(null, "example.org", "a.ts.net b.ts.net", "bad.test.ts.net", "test.ts.net.example.org")) {
            assertThrows(IOException::class.java) { Tailnet.checkDomain(wrong) }
        }
    }

    @Test fun acceptsOnlyCanonicalAddressesInTheTailnetRange() {
        for (host in listOf("100.64.0.8", "100.127.255.254")) assertTrue(Tailnet.isTailAddress(host))
        for (host in listOf("localhost", "100.63.0.8", "100.128.0.8", "100.064.0.8", "100.64.0.8@127.0.0.1",
            "100.64.256.1", "0.0.0.0", "192.168.0.2", "127.0.0.1")) assertFalse(Tailnet.isTailAddress(host))
    }
}
