package app.gamenative.display

import com.winlator.core.envvars.EnvVars
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VkBasaltEffectsTest {
    private val shaders = File("/data/user/0/app.gamenative/files/reshade/Shaders")
    private val userStage = File("/data/user/0/app.gamenative/files/vkbasalt/user")
    private val dirs = VkBasaltEffects.Dirs(shaders, userStage)

    private val effects = listOf(
        VkBasaltEffects.Effect("smaa", "SMAA", false),
        VkBasaltEffects.Effect("fxaa", "FXAA", false),
        VkBasaltEffects.Effect("deband", "Deband", false),
        VkBasaltEffects.Effect("gamenative/Vivid.fx", "Vivid", true),
        VkBasaltEffects.Effect("gamenative/Film Grain.fx", "Grain", true),
        VkBasaltEffects.Effect("user/qUINT_mxao.fx", "qUINT_mxao.fx", true),
        VkBasaltEffects.Effect("user/Glamarye_Fast_Effects.fx#Glamarye_Fast_Effects_with_Fake_GI", "Glamarye: GI", true),
    )

    /** GameNative vkBasalt's Config::readConfigLine (cpp/vkbasalt/config.cpp), line for line. */
    private fun vkBasaltParse(text: String): Map<String, String> {
        val options = mutableMapOf<String, String>()
        for (line in text.lines()) {
            val key = StringBuilder()
            val value = StringBuilder()
            var inQuotes = false
            var foundEquals = false
            fun append(c: Char) = if (foundEquals) value.append(c) else key.append(c)
            loop@ for (c in line) {
                if (inQuotes) {
                    if (c == '"') inQuotes = false else append(c)
                    continue
                }
                when (c) {
                    '#' -> break@loop
                    '"' -> inQuotes = true
                    '\t', ' ' -> {}
                    '=' -> if (foundEquals) append(c) else foundEquals = true
                    else -> append(c)
                }
            }
            if (key.isNotEmpty() && value.isNotEmpty()) options[key.toString()] = value.toString()
        }
        return options
    }

    @Test
    fun noSelectionKeepsInlineSharpnessConfig() {
        assertNull(VkBasaltEffects.buildConfig(effects, emptyList(), dirs, "cas", 80, 100))
        assertNull(VkBasaltEffects.buildConfig(effects, listOf("removed/Old.fx"), dirs, "None", 100, 100))
    }

    @Test
    fun effectsRunInListOrderWithSharpnessLast() {
        val text = VkBasaltEffects.buildConfig(
            effects, listOf("gamenative/Vivid.fx", "smaa", "removed/Old.fx"), dirs, "dls", 50, 25,
        )!!
        val opts = vkBasaltParse(text)
        assertEquals("smaa:rs_gamenative_vivid:dls", opts["effects"])
        assertEquals("$shaders/gamenative/Vivid.fx", opts["rs_gamenative_vivid"])
        assertEquals("0.5", opts["dlsSharpness"])
        assertEquals("0.25", opts["dlsDenoise"])
        assertEquals("$shaders/gamenative", opts["reshadeIncludePath"])
        assertEquals("${shaders.parentFile}/Textures", opts["reshadeTexturePath"])
        assertEquals("RESHADE_DEPTH_INPUT_IS_REVERSED=0", opts["reshadePreprocessorDefinitions"])
        assertEquals("True", opts["enableOnLaunch"])
        // the bundled effects never read depth, so the depth hooks stay out of the way
        assertFalse(opts.containsKey("depthCapture"))
    }

    @Test
    fun pathsSurviveVkBasaltParsing() {
        // vkBasalt drops unquoted spaces; the quoted value keeps them.
        val text = VkBasaltEffects.buildConfig(effects, listOf("gamenative/Film Grain.fx"), dirs, "cas", 100, 100)!!
        val opts = vkBasaltParse(text)
        assertEquals("rs_gamenative_film_grain:cas", opts["effects"])
        assertEquals("$shaders/gamenative/Film Grain.fx", opts["rs_gamenative_film_grain"])
        assertEquals("1.0", opts["casSharpness"])
    }

    @Test
    fun builtInOnlyNeedsNoReshadePaths() {
        val opts = vkBasaltParse(VkBasaltEffects.buildConfig(effects, listOf("fxaa", "deband"), dirs, "None", 100, 100)!!)
        assertEquals("fxaa:deband", opts["effects"])
        assertFalse(opts.containsKey("reshadeIncludePath"))
    }

    @Test
    fun userEffectsGetDepthTechniqueAndTheirFolders() {
        val text = VkBasaltEffects.buildConfig(
            effects,
            listOf("user/qUINT_mxao.fx", "user/Glamarye_Fast_Effects.fx#Glamarye_Fast_Effects_with_Fake_GI", "gamenative/Vivid.fx"),
            dirs, "None", 100, 100,
        )!!
        val opts = vkBasaltParse(text)
        assertEquals(
            "rs_gamenative_vivid:rs_user_quint_mxao:rs_user_glamarye_fast_effects_glamarye_fast_effects_with_fake_gi",
            opts["effects"],
        )
        assertEquals("$userStage/Shaders/qUINT_mxao.fx", opts["rs_user_quint_mxao"])
        assertEquals(
            "Glamarye_Fast_Effects_with_Fake_GI",
            opts["rs_user_glamarye_fast_effects_glamarye_fast_effects_with_fake_giTechnique"],
        )
        assertFalse(opts.containsKey("rs_user_quint_mxaoTechnique"))
        assertEquals("on", opts["depthCapture"])
        assertEquals("$shaders/gamenative:$userStage/Shaders", opts["reshadeIncludePath"])
        assertEquals("$userStage/Textures:${shaders.parentFile}/Textures", opts["reshadeTexturePath"])
    }

    @Test
    fun settingsFileComesLastAndWins() {
        val settings = """
            # depth for a game with reversed Z, and a stronger MXAO
            reshadePreprocessorDefinitions = "RESHADE_DEPTH_INPUT_IS_REVERSED=1,RESHADE_DEPTH_LINEARIZATION_FAR_PLANE=500.0"
            MXAO_SSAO_AMOUNT = 1.5
        """.trimIndent()
        val opts = vkBasaltParse(VkBasaltEffects.buildConfig(effects, listOf("user/qUINT_mxao.fx"), dirs, "None", 100, 100, settings)!!)
        assertEquals("RESHADE_DEPTH_INPUT_IS_REVERSED=1,RESHADE_DEPTH_LINEARIZATION_FAR_PLANE=500.0", opts["reshadePreprocessorDefinitions"])
        assertEquals("1.5", opts["MXAO_SSAO_AMOUNT"])
    }

    @Test
    fun techniquesSkipComments() {
        val src = """
            // technique Old { pass { } }
            /* technique Hidden
               { pass {} } */
            technique First < ui_label = "a"; > { pass { VertexShader = V; PixelShader = P; } }
              technique Second { pass { VertexShader = V; PixelShader = P; } }
            technique First { }
        """.trimIndent()
        assertEquals(listOf("First", "Second"), VkBasaltEffects.techniques(src))
    }

    @Test
    fun userFolderListsOneEntryPerTechnique() {
        val dir = Files.createTempDirectory("shaders").toFile()
        try {
            File(dir, "ReShade.fxh").writeText("namespace ReShade { }")
            File(dir, "Single.fx").writeText("technique Only { pass { } }")
            File(dir, "Multi.fx").writeText("technique A { pass { } }\ntechnique B { pass { } }")
            File(dir, "Empty.fx").writeText("// no techniques")
            File(dir, "pack").mkdirs()
            File(dir, "pack/Deep.fx").writeText("technique Deep { pass { } }")
            val found = VkBasaltEffects.userEffects(dir)
            assertEquals(
                listOf("user/Multi.fx#A", "user/Multi.fx#B", "user/pack/Deep.fx", "user/Single.fx"),
                found.map { it.id },
            )
            assertEquals(listOf("Multi.fx: A", "Multi.fx: B", "pack/Deep.fx", "Single.fx"), found.map { it.label })
            assertTrue(found.all { it.reshade && it.user })
        } finally {
            dir.deleteRecursively()
        }
        assertTrue(VkBasaltEffects.userEffects(File("/nonexistent/shaders")).isEmpty())
    }

    @Test
    fun perGameSettingsFollowTheGlobalFile() {
        val dir = Files.createTempDirectory("reshade").toFile()
        try {
            assertNull(VkBasaltEffects.extraSettings(dir, "STEAM_24240"))
            File(dir, "settings.conf").writeText("MXAO_SSAO_AMOUNT = 1.0\n")
            File(dir, "settings").mkdirs()
            File(dir, "settings/STEAM_24240.conf").writeText("MXAO_SSAO_AMOUNT = 1.3\n")
            File(dir, "settings/STEAM_202970.conf").writeText("MXAO_SSAO_AMOUNT = 3.0\n")
            val pdth = VkBasaltEffects.extraSettings(dir, "STEAM_24240")!!
            val opts = vkBasaltParse(VkBasaltEffects.buildConfig(effects, listOf("user/qUINT_mxao.fx"), dirs, "None", 100, 100, pdth)!!)
            assertEquals("1.3", opts["MXAO_SSAO_AMOUNT"])
            assertEquals("MXAO_SSAO_AMOUNT = 1.0", VkBasaltEffects.extraSettings(dir, "STEAM_400"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pdthPresetIdsMatchTheShippedFolderLayout() {
        val dir = Files.createTempDirectory("shaders").toFile()
        try {
            val files = mapOf(
                "0_Daodan/RemoveTint.fx" to "technique RemoveTint { pass { } }",
                "1_Glamarye/Glamayre_Fast_Effects.fx" to
                    "technique Glamarye_Fast_Effects_with_Fake_GI { pass { } }\ntechnique Glamarye_Fast_Effects_without_Fake_GI { pass { } }",
                "1_OtisFX/DepthHaze.fx" to "technique DepthHaze { pass { } }",
                "1_qUINT/qUINT_bloom.fx" to "technique Bloom { pass { } }",
                "1_qUINT/qUINT_deband.fx" to "technique Debanding { pass { } }",
                "1_qUINT/qUINT_lightroom.fx" to "technique Lightroom { pass { } }",
                "1_qUINT/qUINT_mxao.fx" to "technique MXAO { pass { } }",
                "1_qUINT/qUINT_sharp.fx" to "technique DELC_Sharpen { pass { } }",
                "1_qUINT/qUINT_ssr.fx" to "technique SSR { pass { } }",
                "2_Dh/dh_uber_rt.fx" to "technique DH_UBER_RT { pass { } }",
                "2_prod80/PD80_02_Bloom.fx" to "technique prod80_02_Bloom { pass { } }",
                "2_prod80/PD80_03_Filmic_Adaptation.fx" to "technique prod80_03_FilmicTonemap { pass { } }",
                "2_prod80/PD80_04_Contrast_Brightness_Saturation.fx" to "technique T { pass { } }",
            )
            files.forEach { (path, text) -> File(dir, path).apply { parentFile!!.mkdirs() }.writeText(text) }
            val all = listOf(VkBasaltEffects.Effect("smaa", "SMAA", false)) + VkBasaltEffects.userEffects(dir)
            val preset = VkBasaltEffects.parse(app.gamenative.gamefixes.PDTH_REALISTIC_EFFECTS)
            // every preset id is offered, and the stored order is the run order
            assertEquals(preset, all.map { it.id }.filter { it in preset })
            val opts = vkBasaltParse(VkBasaltEffects.buildConfig(all, preset, dirs, "None", 100, 100)!!)
            assertEquals(
                "smaa:rs_user_0_daodan_removetint:rs_user_1_glamarye_glamayre_fast_effects_glamarye_fast_effects_with_fake_gi:" +
                    "rs_user_1_otisfx_depthhaze:rs_user_1_quint_quint_bloom:rs_user_1_quint_quint_deband:rs_user_1_quint_quint_lightroom:rs_user_1_quint_quint_mxao:" +
                    "rs_user_1_quint_quint_sharp:rs_user_1_quint_quint_ssr:rs_user_2_dh_dh_uber_rt",
                opts["effects"],
            )
            assertEquals("on", opts["depthCapture"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clashingKeysStayUnique() {
        val list = listOf(
            VkBasaltEffects.Effect("user/a-b.fx", "a-b.fx", true),
            VkBasaltEffects.Effect("user/a_b.fx", "a_b.fx", true),
        )
        val opts = vkBasaltParse(VkBasaltEffects.buildConfig(list, list.map { it.id }, dirs, "None", 100, 100)!!)
        assertEquals("rs_user_a_b:rs_user_a_b_2", opts["effects"])
        assertEquals("$userStage/Shaders/a-b.fx", opts["rs_user_a_b"])
        assertEquals("$userStage/Shaders/a_b.fx", opts["rs_user_a_b_2"])
    }

    @Test
    fun layerManifestIsValidJson() {
        val json = JSONObject(VkBasaltEffects.layerManifest("/data/app/x/lib/arm64/libvkbasalt_gn.so"))
        val layer = json.getJSONObject("layer")
        assertEquals(VkBasaltEffects.LAYER_NAME, layer.getString("name"))
        assertEquals("/data/app/x/lib/arm64/libvkbasalt_gn.so", layer.getString("library_path"))
        assertEquals("vkBasalt_GetInstanceProcAddr", layer.getJSONObject("functions").getString("vkGetInstanceProcAddr"))
        assertEquals("vkBasalt_GetDeviceProcAddr", layer.getJSONObject("functions").getString("vkGetDeviceProcAddr"))
    }

    @Test
    fun launchEnvSwapsInTheGameNativeLayer() {
        val files = Files.createTempDirectory("files").toFile()
        val lib = Files.createTempDirectory("lib").toFile()
        try {
            File(lib, "libvkbasalt_gn.so").writeText("elf")
            val env = EnvVars()
            env.put("VK_LAYER_PATH", "/root/usr/share/vulkan/implicit_layer.d")
            env.put("VK_INSTANCE_LAYERS", "VK_LAYER_GN_fsr4")
            env.put("ENABLE_VKBASALT", "1")
            env.put("VKBASALT_CONFIG_FILE", "/x/vkBasalt.conf")
            env.put(VkBasaltEffects.ENV_MARKER, "1")
            VkBasaltEffects.applyLaunchEnv(files, lib.path, env)
            val layerDir = File(files, "vkbasalt/layer")
            assertEquals("/root/usr/share/vulkan/implicit_layer.d:${layerDir.path}", env.get("VK_LAYER_PATH"))
            assertEquals("VK_LAYER_GN_fsr4:${VkBasaltEffects.LAYER_NAME}", env.get("VK_INSTANCE_LAYERS"))
            assertFalse(env.has("ENABLE_VKBASALT"))
            assertFalse(env.has(VkBasaltEffects.ENV_MARKER))
            assertEquals("/x/vkBasalt.conf", env.get("VKBASALT_CONFIG_FILE"))
            assertTrue(env.get("VKBASALT_LOG_FILE").endsWith("vkBasalt.log"))
            val manifest = JSONObject(File(layerDir, "vkbasalt_gn.json").readText())
            assertEquals(File(lib, "libvkbasalt_gn.so").path, manifest.getJSONObject("layer").getString("library_path"))
        } finally {
            files.deleteRecursively()
            lib.deleteRecursively()
        }
    }

    @Test
    fun launchEnvKeepsTheShippedLayerWithoutTheLibrary() {
        val files = Files.createTempDirectory("files").toFile()
        try {
            val env = EnvVars()
            env.put("ENABLE_VKBASALT", "1")
            env.put(VkBasaltEffects.ENV_MARKER, "1")
            VkBasaltEffects.applyLaunchEnv(files, "/nonexistent", env)
            assertEquals("1", env.get("ENABLE_VKBASALT"))
            assertFalse(env.has("VK_INSTANCE_LAYERS"))
            // no marker: nothing at all
            val untouched = EnvVars()
            untouched.put("ENABLE_VKBASALT", "1")
            VkBasaltEffects.applyLaunchEnv(files, "/nonexistent", untouched)
            assertEquals("1", untouched.get("ENABLE_VKBASALT"))
        } finally {
            files.deleteRecursively()
        }
    }

    @Test
    fun csvRoundTrip() {
        assertEquals(listOf("smaa", "gamenative/Vivid.fx"), VkBasaltEffects.parse(" smaa, gamenative/Vivid.fx,,smaa "))
        assertEquals("smaa,gamenative/Vivid.fx", VkBasaltEffects.toCsv(listOf("smaa", "gamenative/Vivid.fx")))
        assertTrue(VkBasaltEffects.parse(null).isEmpty())
    }

    @Test
    fun everyManifestEffectShipsWithItsInclude() {
        val root = listOf(File("src/main/assets/reshade"), File("app/src/main/assets/reshade")).first { it.isDirectory }
        val entries = JSONArray(File(root, "all_shaders.json").readText())
        for (i in 0 until entries.length()) {
            val fx = File(root, entries.getJSONObject(i).getString("path"))
            assertTrue("missing ${fx.path}", fx.isFile)
            assertTrue("no ReShade.fxh beside ${fx.path}", File(fx.parentFile, "ReShade.fxh").isFile)
        }
    }

    @Test
    fun userDirPrefersDownloadsThenStorageRoot() {
        val base = Files.createTempDirectory("gnroot").toFile()
        try {
            val downloads = File(base, "Download")
            val root = base
            assertEquals(File(downloads, "GameNative/reshade"), VkBasaltEffects.userDir(downloads, root))
            File(root, "GameNative/reshade").mkdirs()
            assertEquals(File(root, "GameNative/reshade"), VkBasaltEffects.userDir(downloads, root))
            File(downloads, "GameNative/reshade").mkdirs()
            assertEquals(File(downloads, "GameNative/reshade"), VkBasaltEffects.userDir(downloads, root))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun codPresetIdsMatchTheShippedFolderLayout() {
        val dir = Files.createTempDirectory("shaders").toFile()
        try {
            val files = mapOf(
                "0_Daodan/RemoveTint.fx" to "technique RemoveTint { pass { } }",
                "1_Glamarye/Glamayre_Fast_Effects.fx" to
                    "technique Glamarye_Fast_Effects_with_Fake_GI { pass { } }\ntechnique Glamarye_Fast_Effects_without_Fake_GI { pass { } }",
                "1_OtisFX/DepthHaze.fx" to "technique DepthHaze { pass { } }",
                "1_qUINT/qUINT_bloom.fx" to "technique Bloom { pass { } }",
                "1_qUINT/qUINT_deband.fx" to "technique Debanding { pass { } }",
                "1_qUINT/qUINT_lightroom.fx" to "technique Lightroom { pass { } }",
                "1_qUINT/qUINT_mxao.fx" to "technique MXAO { pass { } }",
                "1_qUINT/qUINT_sharp.fx" to "technique DELC_Sharpen { pass { } }",
                "1_qUINT/qUINT_ssr.fx" to "technique SSR { pass { } }",
                "2_Dh/dh_uber_rt.fx" to "technique DH_UBER_RT { pass { } }",
                "2_prod80/PD80_02_Bloom.fx" to "technique prod80_02_Bloom { pass { } }",
            )
            files.forEach { (path, text) -> File(dir, path).apply { parentFile!!.mkdirs() }.writeText(text) }
            val all = listOf(VkBasaltEffects.Effect("smaa", "SMAA", false)) + VkBasaltEffects.userEffects(dir)
            val preset = VkBasaltEffects.parse(app.gamenative.gamefixes.COD_REALISTIC_EFFECTS)
            assertEquals(preset, all.map { it.id }.filter { it in preset })
            val opts = vkBasaltParse(VkBasaltEffects.buildConfig(all, preset, dirs, "None", 100, 100)!!)
            assertEquals(
                "smaa:rs_user_0_daodan_removetint:rs_user_1_glamarye_glamayre_fast_effects_glamarye_fast_effects_with_fake_gi:" +
                    "rs_user_1_otisfx_depthhaze:rs_user_1_quint_quint_bloom:rs_user_1_quint_quint_deband:rs_user_1_quint_quint_lightroom:rs_user_1_quint_quint_mxao:" +
                    "rs_user_1_quint_quint_sharp:rs_user_1_quint_quint_ssr:rs_user_2_dh_dh_uber_rt",
                opts["effects"],
            )
            assertEquals("on", opts["depthCapture"])
        } finally {
            dir.deleteRecursively()
        }
    }
}
