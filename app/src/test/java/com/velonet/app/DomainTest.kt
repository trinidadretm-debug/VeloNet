package com.velonet.app

import com.velonet.app.data.export.CsvExporter
import com.velonet.app.data.local.SampleCodec
import com.velonet.app.domain.model.SpeedTestResult
import com.velonet.app.domain.model.TestStatus
import com.velonet.app.domain.monitor.HourState
import com.velonet.app.domain.monitor.OutageCalculator
import com.velonet.app.domain.rating.ConnectionRater
import com.velonet.app.domain.rating.QualityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionRaterTest {
    @Test fun `fibra rápida es excelente`() {
        val q = ConnectionRater.rate(300.0, 100.0, 12.0, 2.0, 0.0)
        assertEquals(QualityLevel.EXCELLENT, q.level)
        assertTrue(q.activities.all { it.ok })
    }
    @Test fun `ping alto impide jugar bien`() {
        val q = ConnectionRater.rate(80.0, 20.0, 120.0, 30.0, 0.0)
        assertEquals("Retraso alto", q.activities.first { it.activity == "Juegos en línea" }.verdict)
    }
    @Test fun `conexión muy lenta es mala`() = assertEquals(QualityLevel.POOR, ConnectionRater.rate(0.8, 0.3, 200.0, 50.0, 5.0).level)
    @Test fun `conexión media es buena`() = assertEquals(QualityLevel.GOOD, ConnectionRater.rate(12.0, 4.0, 60.0, 10.0, 0.0).level)
}

class OutageCalculatorTest {
    private fun ok(t: Long, down: Double = 50.0) = SpeedTestResult(timestamp = t, status = TestStatus.OK, downloadMbps = down, isAutomatic = true)
    private fun off(t: Long) = SpeedTestResult(timestamp = t, status = TestStatus.NO_CONNECTION, isAutomatic = true)
    private val h = 3_600_000L

    @Test fun `agrupa fallos consecutivos en una caída`() {
        val periods = OutageCalculator.outages(listOf(ok(0), off(1 * h), off(2 * h), ok(3 * h)))
        assertEquals(1, periods.size)
        assertEquals(1 * h, periods[0].start)
        assertEquals(3 * h, periods[0].end)
        assertEquals(2 * h, periods[0].durationMs(now = 10 * h))
    }
    @Test fun `caída en curso no tiene fin`() {
        val p = OutageCalculator.outages(listOf(ok(0), off(5 * h))).single()
        assertNull(p.end)
        assertEquals(3 * h, p.durationMs(now = 8 * h))
    }
    @Test fun `con el monitor apagado la caída acaba en el último fallo`() {
        val p = OutageCalculator.outages(listOf(ok(0), off(1 * h), off(2 * h)), now = 3 * h, monitoring = false).single()
        assertEquals(2 * h, p.end)
    }
    @Test fun `un hueco largo sin pruebas no alarga la caída`() {
        val p = OutageCalculator.outages(listOf(off(1 * h), off(2 * h), ok(50 * h)), now = 51 * h, maxGapMs = 6 * h).single()
        assertEquals(2 * h, p.end)
        assertEquals(2 * h, OutageCalculator.outages(listOf(off(2 * h)), now = 20 * h, maxGapMs = 6 * h).single().end)
        assertNull(OutageCalculator.outages(listOf(off(2 * h)), now = 5 * h, maxGapMs = 6 * h).single().end)
    }
    @Test fun `un error del servidor no es una caída`() {
        val error = SpeedTestResult(timestamp = h, status = TestStatus.ERROR, isAutomatic = true)
        assertTrue(OutageCalculator.outages(listOf(ok(0), error)).isEmpty())
    }
    @Test fun `línea de tiempo prioriza sin conexión sobre lenta`() {
        val now = 24 * h
        val cells = OutageCalculator.hourlyTimeline(
            listOf(ok(0 * h + 10, down = 5.0), off(0 * h + 20), ok(5 * h + 1, down = 5.0), ok(6 * h + 1)),
            now = now, thresholdMbps = 20.0,
        )
        assertEquals(HourState.OFFLINE, cells[0])
        assertEquals(HourState.SLOW, cells[5])
        assertEquals(HourState.OK, cells[6])
        assertEquals(HourState.NO_DATA, cells[10])
    }
    @Test fun `porcentaje en línea`() =
        assertEquals(75.0, OutageCalculator.uptimePercent(listOf(ok(0), ok(1), ok(2), off(3)))!!, 1e-9)
}

class DateRangeTest {
    @Test fun `los días elegidos son días locales completos`() {
        val zone = java.time.ZoneId.of("America/Santo_Domingo")
        val utcMidnight = java.time.Instant.parse("2026-12-05T00:00:00Z").toEpochMilli()
        val r = com.velonet.app.ui.history.DateRange.ofDays(utcMidnight, utcMidnight, zone)
        assertEquals("5/12", r.label)
        assertEquals(java.time.Instant.parse("2026-12-05T04:00:00Z").toEpochMilli(), r.start)
        assertEquals(java.time.Instant.parse("2026-12-06T04:00:00Z").toEpochMilli() - 1, r.end)
    }
}

class ComparisonsTest {
    private val utc = java.time.ZoneOffset.UTC
    private fun test(hour: Int, down: Double, wifi: String? = "Casa", server: String = "Cloudflare") = SpeedTestResult(
        timestamp = hour * 3_600_000L, downloadMbps = down, uploadMbps = down / 2, pingMs = 20.0,
        connectionType = com.velonet.app.domain.model.ConnectionType.WIFI, wifiName = wifi, serverName = server,
    )
    private val cmp = com.velonet.app.domain.stats.Comparisons

    @Test fun `agrupa por red de más rápida a más lenta`() {
        val groups = cmp.byNetwork(listOf(test(1, 10.0), test(2, 30.0), test(3, 100.0, wifi = "Oficina"), test(4, 5.0, wifi = null)))
        assertEquals(listOf("WiFi · Oficina", "WiFi · Casa", "WiFi"), groups.map { it.label })
        assertEquals(20.0, groups[1].downMbps, 1e-9)
        assertEquals(2, groups[1].count)
    }
    @Test fun `agrupa por franja horaria en orden`() {
        val groups = cmp.byHour(listOf(test(23, 10.0), test(5, 50.0), test(6, 40.0)), utc)
        assertEquals(listOf(cmp.HOUR_BANDS[0], cmp.HOUR_BANDS[1], cmp.HOUR_BANDS[3]), groups.map { it.label })
    }
    @Test fun `porcentaje del plan`() {
        assertEquals(80.0, cmp.planPercent(80.0, 100)!!, 1e-9)
        assertNull(cmp.planPercent(80.0, 0))
    }
    @Test fun `informe cuenta pruebas bajo el plan y caídas del periodo`() {
        val settings = com.velonet.app.domain.model.AppSettings(planDownMbps = 100, monitorEnabled = true)
        val h = 3_600_000L
        val off = SpeedTestResult(timestamp = 7 * h, status = TestStatus.NO_CONNECTION, isAutomatic = true)
        val ok = test(8, 90.0).copy(isAutomatic = true)
        val r = com.velonet.app.domain.report.ReportData.build(listOf(test(1, 90.0), test(6, 50.0), ok), listOf(off, ok), settings, 5 * h, 10 * h)
        assertEquals(2, r.tests.size)   // la de la hora 1 queda fuera
        assertEquals(1, r.belowPlan)
        assertEquals(1, r.outages.size)
        assertEquals(50.0, r.uptimePercent!!, 1e-9)
    }
    @Test fun `consumo mensual máximo del monitor`() =
        assertEquals(72_000_000_000L, com.velonet.app.domain.stats.SpeedStats.monitorMonthlyMaxBytes(30))
}

class SampleCodecTest {
    @Test fun `ida y vuelta de muestras`() {
        val values = listOf(1.5, 87.42, 0.0, 950.13)
        assertEquals(values, SampleCodec.decode(SampleCodec.encode(values)))
        assertEquals(emptyList<Double>(), SampleCodec.decode(""))
    }

    @Test fun `CSV con cabecera y escapado`() {
        val csv = CsvExporter.toCsv(
            listOf(SpeedTestResult(timestamp = 0, downloadMbps = 92.6, uploadMbps = 21.3, pingMs = 18.0, wifiName = "Casa, 5G")),
        )
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("descarga_mbps"))
        assertTrue(lines[1].contains("92.60,21.30,18.0"))
        assertTrue(lines[1].contains("\"Casa, 5G\""))
    }
}

class CloudflareTraceTest {
    @Test fun `parsea cdn-cgi trace`() {
        val map = com.velonet.app.data.server.CloudflareServer.parseTrace("fl=1\nip=203.0.113.7\ncolo=MIA\nloc=DO\nwarp=off\n")
        assertEquals("203.0.113.7", map["ip"])
        assertEquals("MIA", map["colo"])
        assertEquals("DO", map["loc"])
    }
}

class ServersTest {
    @Test fun `locate de M-Lab elige el primer servidor`() {
        val json = """{"results":[{"machine":"mlab3-mia05.mlab-oti.measurement-lab.org","location":{"city":"Miami","country":"US"},
            "urls":{"wss:///ndt/v7/download":"wss://ndt-mlab3-mia05.example.org/ndt/v7/download?access_token=x",
                    "wss:///ndt/v7/upload":"wss://ndt-mlab3-mia05.example.org/ndt/v7/upload?access_token=x"}}]}"""
        val server = com.velonet.app.data.server.MlabServer.parseLocate(json)!!
        assertEquals("mlab3-mia05.mlab-oti.measurement-lab.org", server.machine)
        assertEquals(1, server.maxConnections)
        assertEquals("https://ndt-mlab3-mia05.example.org/ndt/v7/download", server.pingRequest().url.toString())
        assertEquals("net.measurementlab.ndt.v7", server.webSocketRequest(true).header("Sec-WebSocket-Protocol"))
    }

    @Test fun `escalado de mensajes NDT7`() {
        val ndt = com.velonet.app.data.server.Ndt7Server
        assertEquals(8192, ndt.nextMessageSize(8192, 8192))            // aún no se envió 16×
        assertEquals(16384, ndt.nextMessageSize(8192, 8192L * 16))      // duplica
        assertEquals(1 shl 24, ndt.nextMessageSize(1 shl 24, Long.MAX_VALUE)) // tope 16 MiB
    }

    @Test fun `solo se aceptan URLs https`() {
        val valid = com.velonet.app.data.server.LibreSpeedServer::isValidUrl
        assertTrue(valid("https://speed.example.com"))
        assertTrue(!valid("http://speed.example.com"))
        assertTrue(!valid("https://"))
        assertTrue(!valid(""))
    }

    @Test fun `M-Lab no se usa sin consentimiento`() {
        val provider = com.velonet.app.data.server.ServerProvider(com.velonet.app.data.server.ServerCatalog(okhttp3.OkHttpClient()))
        val settings = com.velonet.app.domain.model.AppSettings(serverType = com.velonet.app.domain.model.ServerType.MLAB)
        assertEquals("Cloudflare", provider.serverFor(settings).name)
        assertEquals("Google · M-Lab", provider.serverFor(settings.copy(mlabConsent = true)).name)
    }

    @Test fun `lista pública de LibreSpeed`() {
        val json = """[{"name":"Miami (X)","server":"https://mia.example.net/backend","id":7,"dlURL":"garbage.php",
            "ulURL":"empty.php","pingURL":"empty.php","getIpURL":"getIP.php","sponsorName":"X"},
            {"name":"Roto","server":"","id":8}]"""
        val list = com.velonet.app.data.server.ServerCatalog.parse(json)
        assertEquals(1, list.size)
        val req = list[0].toServer().downloadRequest(25_000_000)
        assertTrue(req.url.toString().startsWith("https://mia.example.net/backend/garbage.php?ckSize=24"))
    }
}

class StarlinkProtoTest {
    /** Escritor mínimo de protobuf solo para construir mensajes de prueba. */
    private class Pb {
        private val out = java.io.ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (true) { if (x and 0x7F.inv().toLong() == 0L) { out.write(x.toInt()); return }; out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 } }
        fun int(f: Int, v: Long) = apply { varint((f.toLong() shl 3) or 0); varint(v) }
        fun float(f: Int, v: Float) = apply { varint((f.toLong() shl 3) or 5); val b = java.lang.Float.floatToIntBits(v); for (i in 0 until 4) out.write((b ushr (8 * i)) and 0xFF) }
        fun bytes(f: Int, b: ByteArray) = apply { varint((f.toLong() shl 3) or 2); varint(b.size.toLong()); out.write(b) }
        fun str(f: Int, s: String) = bytes(f, s.toByteArray())
        fun msg(f: Int, m: Pb) = bytes(f, m.build())
        fun build(): ByteArray = out.toByteArray()
    }

    @Test fun `petición get_status codificada`() {
        val framed = com.velonet.app.data.starlink.StarlinkProto.frame(com.velonet.app.data.starlink.StarlinkProto.GET_STATUS_REQUEST)
        assertEquals(listOf(0, 0, 0, 0, 3, 0xE2, 0x3E, 0x00), framed.map { it.toInt() and 0xFF })
    }

    @Test fun `estado de la antena`() {
        val status = Pb()
            .msg(1, Pb().str(1, "ut-id").str(2, "rev4_test").str(3, "2026.11.23").str(4, "DO"))
            .msg(2, Pb().int(1, 28641))
            .float(1009, 25.8f)
            .float(1007, 20_842_092f)
            .float(1008, 6_179_837f)
            .msg(1004, Pb().float(1, 0.02f).int(5, 1))
            .msg(1005, Pb().int(6, 1))
            .msg(1015, Pb().int(1, 1).int(2, 17))
            .int(1016, 1000)
            .int(1018, 1)
            .float(1011, 14.3f).float(1012, 69.9f)
        val response = Pb().int(3, 45).msg(2004, status).build()
        val trailer = "grpc-status: 0\r\n".toByteArray()
        val body = com.velonet.app.data.starlink.StarlinkProto.frame(response) +
            byteArrayOf(0x80.toByte(), 0, 0, 0, trailer.size.toByte()) + trailer

        val message = com.velonet.app.data.starlink.StarlinkProto.unframe(body)!!
        val s = com.velonet.app.data.starlink.StarlinkProto.parseStatusResponse(message)!!
        assertEquals("rev4_test", s.hardwareVersion)
        assertEquals("DO", s.countryCode)
        assertEquals(28641L, s.uptimeSeconds)
        assertEquals(25.8, s.popLatencyMs!!, 0.01)
        assertEquals(0.0, s.popDropRate, 0.0)          // ausente en proto3 = 0
        assertEquals(20.84, s.downlinkBps / 1e6, 0.01)
        assertEquals(0.02, s.fractionObstructed, 1e-6)
        assertTrue(s.currentlyObstructed)
        assertEquals(17, s.gpsSats)
        assertEquals(1000, s.ethSpeedMbps)
        assertEquals(listOf("Ethernet lenta (revisa el cable)"), s.alerts)
        assertTrue(s.isOnline)
    }

    @Test fun `trailer con error devuelve null`() {
        val trailer = "grpc-status: 12\r\n".toByteArray()
        val body = byteArrayOf(0x80.toByte(), 0, 0, 0, trailer.size.toByte()) + trailer
        assertNull(com.velonet.app.data.starlink.StarlinkProto.unframe(body))
    }
}
