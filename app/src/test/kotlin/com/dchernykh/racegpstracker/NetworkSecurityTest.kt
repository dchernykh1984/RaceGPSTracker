package com.dchernykh.racegpstracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** The roots the app carries beside the system's (R4): each a certificate, each the one meant, each trusted. */
class NetworkSecurityTest {
    private val pinned =
        mapOf(
            "isrg_root_x1" to "96BCEC06264976F37460779ACF28C5A7CFE8A3C0AAE11A8FFCEE05C0BDDF08C6",
            "isrg_root_x2" to "69729B8E15A86EFC177A57AFB7171DFC64ADD28C2FCA8CF1507E34453CCB1470",
            "gts_root_r1" to "D947432ABDE7B7FA90FC2E6B59101B1280E0E1C7E4E40FA3C6887FFF57A7F4CF",
            "gts_root_r2" to "8D25CD97229DBF70356BDA4EB3CC734031E24CF00FAFCFD32DC76EB5841C7EA8",
            "gts_root_r3" to "34D8A73EE208D9BCDB0D956520934B4E40E69482596E8B6F73C8426B010A6F48",
            "gts_root_r4" to "349DFA4058C5E263123B398AE795573C4E1313C83FE68F93556CD5E8031B3C7D",
            "ssl_com_root_rsa" to "85666A562EE0BE5CE925C1D8890A6F76A87EC16D4D7D5F29EA7419CF20123B69",
            "ssl_com_root_ecc" to "3417BB06CC6007DA1B961C920B8AB4CE3FAD820E4AA30B9ACBC4A74EBDCEBC65",
            "ssl_com_tls_rsa_2022" to "8FAF7D2E2CB4709BB8E0B33666BF75A5DD45B5DE480F8EA8D4BFE6BEBC17F2ED",
            "ssl_com_tls_ecc_2022" to "C32FFD9F46F936D16C3673990959434B9AD60AAFBB9E7CF33654F144CC1BA143",
        )

    @Test
    fun everyRootCarriedIsTheOneMeant() {
        val factory = CertificateFactory.getInstance("X.509")
        for ((name, fingerprint) in pinned) {
            val certificate =
                File(
                    "src/main/res/raw/$name.pem",
                ).inputStream().use { factory.generateCertificate(it) as X509Certificate }
            val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            assertEquals(name, fingerprint, digest.joinToString("") { "%02X".format(it) })
            assertEquals(name, certificate.subjectX500Principal, certificate.issuerX500Principal) // a root
        }
    }

    @Test
    fun bothBuildsTrustTheSystemAndEveryRootCarried() {
        for (config in listOf(
            "src/main/res/xml/network_security_config.xml",
            "src/debug/res/xml/network_security_config.xml",
        )) {
            val text = File(config).readText()
            assertTrue(config, "<certificates src=\"system\" />" in text)
            for (name in pinned.keys) assertTrue("$config: $name", "@raw/$name\"" in text)
        }
    }
}
