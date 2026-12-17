package app.gamenative.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WarpVpnTest {
    // Shape of a real /v0a1922/reg reply (Dec 2026), ids and keys replaced
    private val reply = """
        {"id":"abc","token":"tok","warp_enabled":false,
         "config":{"peers":[{"public_key":"bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
           "endpoint":{"v4":"162.159.192.5:0","v6":"[2606:4700:d0::a29f:c005]:0","host":"engage.cloudflareclient.com:2408","ports":[2408,500,1701,4500]}}],
           "interface":{"addresses":{"v4":"172.16.0.2","v6":"2606:4700:110:8b04::1"}}}}
    """.trimIndent()

    @Test
    fun registrationReplyGivesTunnelSettings() {
        val account = WarpVpn.parseRegistration(JSONObject(reply), "PRIVATE")
        assertEquals("162.159.192.5:2408", account.getString("endpoint"))
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", account.getString("peerPublicKey"))
        assertEquals("172.16.0.2", account.getString("v4"))
        assertEquals("2606:4700:110:8b04::1", account.getString("v6"))
        assertEquals("PRIVATE", account.getString("privateKey"))
        assertEquals("tok", account.getString("token"))
    }

    @Test
    fun missingV4EndpointFallsBackToDefault() {
        val noEndpoint = JSONObject(reply).apply {
            getJSONObject("config").getJSONArray("peers").getJSONObject(0).remove("endpoint")
        }
        assertEquals("162.159.192.1:2408", WarpVpn.parseRegistration(noEndpoint, "P").getString("endpoint"))
    }

    @Test
    fun parseTrace_readsWarpState() {
        assertEquals("104.28.1.2" to "on", WarpVpn.parseTrace("fl=1\nip=104.28.1.2\nwarp=on\ngateway=off\n"))
        assertEquals("1.2.3.4" to "off", WarpVpn.parseTrace("ip=1.2.3.4\nwarp=off"))
        assertNull(WarpVpn.parseTrace("<html>blocked</html>"))
    }
}
