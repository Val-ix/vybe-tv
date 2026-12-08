package io.github.valix.vybe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReportTest {
    private val crash = """Vybe 2.6.2 (30) on Amazon AFTKA, Android 9
Thread: main

java.lang.IllegalStateException: Can't open http://10.20.30.40:32400/library/parts/123/file.mkv?X-Plex-Token=abcDEF123456789xyzQWERTY for someone@example.com at /storage/emulated/0/Movies/Jaws (1975).mkv
	at io.github.valix.vybe.Player.start(Player.kt:120)
""" + (1..40).joinToString("") { "\tat io.github.valix.vybe.Thing${it}.run(Thing.kt:$it)\n" } + """Caused by: java.io.IOException: token=supersecretvalue1234 host fe80::1c2b:3d4e:5f60:7a8b refused playing The Fall Guy.mkv
	at java.net.Socket.connect(Socket.java:1)
	... 12 more

Last things the app did:
12/07 10:00  Playing Jaws (1975)
"""
    @Test fun scrubsAndFits() {
        val f = File.createTempFile("crash-20261207-102200", ".txt"); f.writeText(crash)
        val (t, b) = Report.issue(f)
        val u = Report.url(t, b)
        println("TITLE: $t\n$b\nURL ${u.length}")
        for (bad in listOf("10.20.30", "32400", "abcDEF", "someone@", "Jaws", "supersecret", "fe80", "Playing", "Fall", "1975", ".mkv")) assertFalse(bad, (t + b).contains(bad))
        assertTrue(b.contains("IllegalStateException")); assertTrue(b.contains("Caused by")); assertTrue(b.contains("Player.kt:120"))
        assertTrue(u.length <= 1500)
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(u, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L)); println("QR modules " + m.width)
    }
}
