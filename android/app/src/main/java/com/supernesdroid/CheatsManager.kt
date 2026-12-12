package com.supernesdroid

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.security.MessageDigest

class CheatsManager(private val context: Context) {

    data class CheatEntry(
        val name: String,
        val code: String,
        var enabled: Boolean = false,
        val custom: Boolean = false
    )

    private val prefs = context.getSharedPreferences("snes_cheats", Context.MODE_PRIVATE)
    val cheats = mutableListOf<CheatEntry>()
    private var currentRomKey = ""

    fun loadForRom(romName: String, romBytes: ByteArray) {
        cheats.clear()
        val sha256 = computeSnesSha256(romBytes)
        currentRomKey = sha256.ifEmpty { romName }

        val baseTitle = romName
            .replace(Regex("""\.(zip|sfc|smc|fig|swc)$""", RegexOption.IGNORE_CASE), "")
            .substringBefore('(')
            .trim()
            .lowercase()

        val exactList = mutableListOf<CheatEntry>()
        val fallbackList = mutableListOf<CheatEntry>()

        try {
            BufferedReader(InputStreamReader(context.assets.open("cheats.bml"), Charsets.UTF_8)).use { br ->
                var inExactCart = false
                var inFallbackCart = false
                var inCheat = false
                var cheatName = ""
                var cheatCode = ""

                fun flushCheat() {
                    if (inCheat && cheatCode.isNotEmpty()) {
                        val entry = CheatEntry(cheatName.ifEmpty { cheatCode }, cheatCode)
                        if (inExactCart) exactList.add(entry)
                        else if (inFallbackCart && fallbackList.isEmpty() || inFallbackCart) fallbackList.add(entry)
                    }
                    inCheat = false
                    cheatName = ""
                    cheatCode = ""
                }

                var line: String?
                while (br.readLine().also { line = it } != null) {
                    val raw = line ?: continue
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) {
                        if (inExactCart) {
                            flushCheat()
                            break
                        }
                        if (inFallbackCart && fallbackList.isNotEmpty()) {
                            flushCheat()
                            inFallbackCart = false
                        }
                        continue
                    }

                    if (trimmed.startsWith("cartridge ")) {
                        flushCheat()
                        if (inExactCart) break
                        inFallbackCart = false
                        val cartSha = trimmed.substringAfter("sha256:", "").trim().lowercase()
                        inExactCart = (sha256.isNotEmpty() && cartSha == sha256)
                    } else if (trimmed.startsWith("name:") && !inCheat) {
                        val cartName = trimmed.removePrefix("name:").trim().lowercase()
                        if (!inExactCart && fallbackList.isEmpty() && baseTitle.isNotEmpty()) {
                            val cartBase = cartName.substringBefore('(').trim()
                            if (cartBase == baseTitle) {
                                inFallbackCart = true
                            }
                        }
                    } else if (trimmed == "cheat") {
                        flushCheat()
                        if (inExactCart || inFallbackCart) {
                            inCheat = true
                        }
                    } else if (inCheat) {
                        if (trimmed.startsWith("name:")) {
                            cheatName = trimmed.removePrefix("name:").trim()
                        } else if (trimmed.startsWith("code:")) {
                            cheatCode = trimmed.removePrefix("code:").trim()
                        }
                    }
                }
                flushCheat()
            }
        } catch (_: Exception) {}

        cheats.addAll(if (exactList.isNotEmpty()) exactList else fallbackList)

        // Load custom cheats for this ROM
        val customJson = prefs.getString("custom_$currentRomKey", null)
        if (!customJson.isNullOrEmpty()) {
            try {
                val arr = JSONArray(customJson)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    cheats.add(
                        CheatEntry(
                            name = o.optString("name", "Custom"),
                            code = o.optString("code", ""),
                            enabled = false,
                            custom = true
                        )
                    )
                }
            } catch (_: Exception) {}
        }

        // Restore enabled states
        val enabledSet = prefs.getStringSet("enabled_$currentRomKey", emptySet()) ?: emptySet()
        for (c in cheats) {
            c.enabled = c.code in enabledSet
        }
        applyToCore()
    }

    fun addCustomCheat(name: String, code: String) {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) return
        val entry = CheatEntry(name.trim().ifEmpty { cleanCode }, cleanCode, enabled = true, custom = true)
        cheats.add(0, entry)
        saveCustomCheats()
        saveEnabledStates()
        applyToCore()
    }

    fun setCheatEnabled(index: Int, enabled: Boolean) {
        if (index !in cheats.indices) return
        cheats[index].enabled = enabled
        saveEnabledStates()
        applyToCore()
    }

    fun applyToCore() {
        SnesCore.nativeCheatReset()
        var idx = 0
        for (c in cheats) {
            if (c.enabled) {
                SnesCore.nativeCheatSet(idx++, true, c.code)
            }
        }
    }

    private fun saveEnabledStates() {
        val set = cheats.filter { it.enabled }.map { it.code }.toSet()
        prefs.edit().putStringSet("enabled_$currentRomKey", set).apply()
    }

    private fun saveCustomCheats() {
        val arr = JSONArray()
        for (c in cheats) {
            if (!c.custom) continue
            arr.put(JSONObject().apply {
                put("name", c.name)
                put("code", c.code)
            })
        }
        prefs.edit().putString("custom_$currentRomKey", arr.toString()).apply()
    }

    private fun computeSnesSha256(rom: ByteArray): String {
        if (rom.isEmpty()) return ""
        return try {
            val offset = if (rom.size % 1024 == 512) 512 else 0
            val md = MessageDigest.getInstance("SHA-256")
            md.update(rom, offset, rom.size - offset)
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }
}
