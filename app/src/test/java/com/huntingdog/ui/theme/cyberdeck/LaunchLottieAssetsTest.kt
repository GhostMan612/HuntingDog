// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.theme.cyberdeck

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// P6 layer 3: the Lottie compositions are raw resources, so a malformed or
// truncated JSON would only fail at runtime on the launch screen. These tests
// parse them in CI and assert the structure Lottie needs. They run in the
// app/ module dir (Gradle unit-test working dir); the app/ prefix fallback
// covers runners that start at the repo root.
class LaunchLottieAssetsTest {

    private fun assetFile(name: String): File {
        val candidates = listOf(
            File("src/main/res/raw/$name"),
            File("app/src/main/res/raw/$name")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("missing $name (cwd=${File(".").absolutePath}; tried $candidates)")
    }

    private fun parse(name: String) = Json.parseToJsonElement(assetFile(name).readText()).jsonObject

    private fun num(obj: kotlinx.serialization.json.JsonObject, key: String): Double =
        obj[key]?.jsonPrimitive?.double ?: error("missing $key")

    @Test fun dialCompositionIsValid() {
        val json = parse("lottie_launch_dial.json")
        assertTrue(json["v"]?.jsonPrimitive?.content?.startsWith("5.") == true)
        assertEquals(30.0, num(json, "fr"), 0.0)
        assertEquals(0.0, num(json, "ip"), 0.0)
        assertEquals(42.0, num(json, "op"), 0.0)
        assertEquals(360.0, num(json, "w"), 0.0)
        assertEquals(360.0, num(json, "h"), 0.0)
        val layers = json["layers"]?.jsonArray ?: error("no layers")
        assertEquals(6, layers.size)
        assertEquals(
            listOf("rings", "ticks-major", "ticks-minor", "sweep", "blip", "hound"),
            layers.map { it.jsonObject["nm"]?.jsonPrimitive?.content }
        )
        // Every layer is a shape layer (ty 4) spanning the whole animation.
        for (layer in layers) {
            val obj = layer.jsonObject
            assertEquals(4.0, num(obj, "ty"), 0.0)
            assertEquals(0.0, num(obj, "ip"), 0.0)
            assertEquals(42.0, num(obj, "op"), 0.0)
            assertTrue(obj["shapes"]?.jsonArray?.isNotEmpty() == true)
        }
        // The sweep rotates one full revolution over the 1.4s.
        val sweep = layers.first {
            it.jsonObject["nm"]?.jsonPrimitive?.content == "sweep"
        }.jsonObject
        val rotation = sweep["ks"]?.jsonObject?.get("r")?.jsonObject ?: error("no sweep rotation")
        assertEquals(1.0, num(rotation, "a"), 0.0)
        val keys = rotation["k"]?.jsonArray ?: error("no sweep keyframes")
        assertEquals(0.0, num(keys[0].jsonObject, "t"), 0.0)
        assertEquals(42.0, num(keys.last().jsonObject, "t"), 0.0)
        val sweepEnd = keys.last().jsonObject["s"]?.jsonArray?.get(0)
            ?.jsonPrimitive?.double ?: error("no sweep end value")
        assertEquals(360.0, sweepEnd, 0.0)
    }

    @Test fun redDialCompositionMatchesDial() {
        val dial = parse("lottie_launch_dial.json")
        val red = parse("lottie_launch_dial_red.json")
        // Same structure, same timing, same layer names — only colours differ.
        assertEquals(dial["fr"], red["fr"])
        assertEquals(dial["op"], red["op"])
        assertEquals(dial["w"], red["w"])
        assertEquals(dial["h"], red["h"])
        val dialLayers = dial["layers"]?.jsonArray ?: error("no layers")
        val redLayers = red["layers"]?.jsonArray ?: error("no layers")
        assertEquals(dialLayers.size, redLayers.size)
        assertEquals(
            dialLayers.map { it.jsonObject["nm"]?.jsonPrimitive?.content },
            redLayers.map { it.jsonObject["nm"]?.jsonPrimitive?.content }
        )
        assertTrue(dial.toString() != red.toString())
    }
}
