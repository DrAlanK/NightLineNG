package com.nightline.ng

import com.nightline.ng.engines.api.*
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.manager.PsiphonRegions
import com.nightline.ng.network.vpn.NightLineVpnService
import com.nightline.ng.core.design.theme.AppThemeStyle
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.flow.MutableStateFlow
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeUiTest {
    @Test fun renderFirstLaunch() = render("home")
    @Test fun renderCoast() = render("coast", AppThemeStyle.NEON_COAST)
    @Test fun renderFrontier() = render("frontier", AppThemeStyle.FRONTIER_DUSK)
    @Test fun renderVintage() = render("vintage", AppThemeStyle.NIGHTLINE_VINTAGE)
    @Test fun renderPaper() = render("paper", AppThemeStyle.NIGHTLINE_PANEL)
    @Test fun renderEmerald() = render("emerald", AppThemeStyle.MIDNIGHT_EMERALD)

    @Test fun canSelectAndReloadPsiphonHops() {
        val app = RuntimeEnvironment.getApplication()
        val store = NightLineStore(app)
        val psi = ProfileConfig("p", "Psiphon", kind = ProfileKind.PSIPHON,
            preferredEngine = EngineType.PSIPHON,
            rawConfig = """{"SponsorId":"test","PropagationChannelId":"test","EmbeddedServerEntries":"fixture"}""")
        store.addProfile(psi)
        store.addProfile(psi.copy(id = "a", name = "Aether", kind = ProfileKind.AETHER,
            preferredEngine = EngineType.AETHER, rawConfig = "aether://warp", aether = AetherConfig()))
        store.addProfile(psi.copy(id = "t", name = "Tor", kind = ProfileKind.TOR,
            preferredEngine = EngineType.TOR, rawConfig = "tor://direct", tor = TorConfig()))
        assertTrue(store.setChainProfile("p", "p") != null)
        assertTrue(store.setChainProfile("p", "t") == null)
        assertTrue(store.setChainProfile("p", "a") == null)
        assertTrue(store.setChainProfile("a", "p") != null)
        assertTrue(!store.setPsiphonRegion("p", "bad"))
        assertTrue(store.setPsiphonRegion("p", "NL"))
        val saved = NightLineStore(app).profiles.value.first { it.id == "p" }
        assertTrue(saved.psiphonRegion == "NL" && saved.chainProfileId == "a")
        assertTrue(PsiphonRegions.read(app, "p").isEmpty())
    }

    // UI fixture only. No service, sockets, IP lookup or public network.
    @Test fun renderConnectedFixture() {
        val node = ProfileConfig("example", "🇳🇱 Amsterdam", rawConfig = "test", countryCode = "NL")
        val values = mapOf(
            "_runningProfile" to node,
            "_sessionMode" to "VPN",
            "_serviceState" to ConnectionState.CONNECTED,
            "_runningPort" to 10808,
            "_trafficStats" to TrafficStats(32_000, 580_000, 400_000, 7_500_000),
            "_downlinkHistory" to List(60) { ((it*17L % 7 + (it/6*13L)%19 + (it/4*3L)%7)*23000) },
            "_uplinkHistory" to List(60) { ((it*13L % 5 + (it/4*7L)%9)*9000) }
        )
        val old = values.map { (field, value) ->
            @Suppress("UNCHECKED_CAST")
            val flow = NightLineVpnService::class.java.getDeclaredField(field).apply { isAccessible=true }
                .get(null) as MutableStateFlow<Any?>
            (flow to flow.value).also { flow.value = value }
        }
        try { render("sample-connected") } finally { old.forEach { (flow,value) -> flow.value = value } }
    }

    private fun render(name: String, style: AppThemeStyle = AppThemeStyle.CALM_DEFAULT) {
        val store = NightLineStore.get(RuntimeEnvironment.getApplication())
        store.updateSettings { it.copy(themeName = style.name) }
        assertTrue(store.settings.value.themeName == style.name)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val root = controller.get().window.decorView
        val size = controller.get().resources.displayMetrics
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        root.measure(exact(size.widthPixels), exact(size.heightPixels))
        root.layout(0, 0, size.widthPixels, size.heightPixels)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(650))
        val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(image))
        val colors = (1..30).flatMap { x -> (1..30).map { y ->
            image.getPixel(image.width * x / 31, image.height * y / 31)
        } }
        val file = File("build/screenshots/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Empty launch screen", colors.distinct().size > 15)
        image.recycle()
        controller.pause().stop().destroy()
    }
}
