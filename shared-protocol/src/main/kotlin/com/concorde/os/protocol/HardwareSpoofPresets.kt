package com.concorde.os.protocol

import kotlinx.serialization.Serializable
import java.util.Random

/**
 * Complete guest Android device identity spoof profile applied to `/system/build.prop`
 * and runtime property overlays inside the ConcordeOS container.
 */
@Serializable
data class HardwareSpoofProfile(
    val profileName: String,
    val brand: String,
    val manufacturer: String,
    val model: String,
    val device: String,
    val product: String,
    val board: String,
    val hardware: String,
    val socModel: String,
    val fingerprint: String,
    val securityPatch: String,
    val bootloaderSerial: String,
) {
    /**
     * Renders deterministic Android `build.prop` / `resetprop` key-value lines for this identity.
     */
    fun toBuildPropLines(): List<String> {
        val socManufacturer = when {
            socModel.startsWith("Tensor", ignoreCase = true) -> "Google"
            socModel.startsWith("MT", ignoreCase = true) -> "Mediatek"
            else -> "Qualcomm"
        }
        return listOf(
            "ro.concorde.spoof.profile=$profileName",
            "ro.product.brand=$brand",
            "ro.product.system.brand=$brand",
            "ro.product.vendor.brand=$brand",
            "ro.product.manufacturer=$manufacturer",
            "ro.product.system.manufacturer=$manufacturer",
            "ro.product.vendor.manufacturer=$manufacturer",
            "ro.product.model=$model",
            "ro.product.system.model=$model",
            "ro.product.vendor.model=$model",
            "ro.product.device=$device",
            "ro.product.system.device=$device",
            "ro.product.vendor.device=$device",
            "ro.build.product=$product",
            "ro.product.name=$product",
            "ro.product.system.name=$product",
            "ro.product.board=$board",
            "ro.hardware=$hardware",
            "ro.soc.manufacturer=$socManufacturer",
            "ro.soc.model=$socModel",
            "ro.build.fingerprint=$fingerprint",
            "ro.system.build.fingerprint=$fingerprint",
            "ro.vendor.build.fingerprint=$fingerprint",
            "ro.build.version.security_patch=$securityPatch",
            "ro.serialno=$bootloaderSerial",
            "ro.boot.serialno=$bootloaderSerial",
            "ro.build.tags=release-keys",
            "ro.build.type=user",
        )
    }

    fun toBuildPropBlock(): String = toBuildPropLines().joinToString(separator = "\n")
}

/**
 * Curated flagship hardware identity presets + deterministic seeded profile generator.
 */
object HardwareSpoofPresets {
    /**
     * Flagship OnePlus 15 (`CPH2723` / Snapdragon `SM8850` / OxygenOS 16).
     */
    val ONEPLUS_15 = HardwareSpoofProfile(
        profileName = "OnePlus 15 (CPH2723)",
        brand = "OnePlus",
        manufacturer = "OnePlus",
        model = "CPH2723",
        device = "OP60F5L1",
        product = "CPH2723",
        board = "sun",
        hardware = "qcom",
        socModel = "SM8850",
        fingerprint = "OnePlus/CPH2723/OP60F5L1:16/BP2A.250905.014/U.19482a1_1:user/release-keys",
        securityPatch = "2026-11-05",
        bootloaderSerial = "eb002815c9a4f102",
    )

    /**
     * Flagship OnePlus 13 (`CPH2653` / Snapdragon 8 Elite `SM8750` / OxygenOS 16).
     */
    val ONEPLUS_13 = HardwareSpoofProfile(
        profileName = "OnePlus 13 (CPH2653)",
        brand = "OnePlus",
        manufacturer = "OnePlus",
        model = "CPH2653",
        device = "OP5D55L1",
        product = "CPH2653",
        board = "sun",
        hardware = "qcom",
        socModel = "SM8750",
        fingerprint = "OnePlus/CPH2653/OP5D55L1:16/BP2A.250805.005/T.18c34f0_1:user/release-keys",
        securityPatch = "2026-10-05",
        bootloaderSerial = "c813f602a19d4e71",
    )

    /**
     * Google Pixel 9 Pro (`komodo` / `Tensor G4`).
     */
    val PIXEL_9_PRO = HardwareSpoofProfile(
        profileName = "Google Pixel 9 Pro (komodo)",
        brand = "google",
        manufacturer = "Google",
        model = "Pixel 9 Pro",
        device = "komodo",
        product = "komodo",
        board = "komodo",
        hardware = "komodo",
        socModel = "Tensor G4",
        fingerprint = "google/komodo/komodo:16/BP2A.250905.004/12894512:user/release-keys",
        securityPatch = "2026-11-05",
        bootloaderSerial = "49081FDAS0049A",
    )

    val ALL_PRESETS: List<HardwareSpoofProfile> = listOf(
        ONEPLUS_15,
        ONEPLUS_13,
        PIXEL_9_PRO,
    )

    fun findPreset(query: String): HardwareSpoofProfile? {
        val trimmed = query.trim()
        return ALL_PRESETS.firstOrNull { preset ->
            preset.profileName.equals(trimmed, ignoreCase = true) ||
                preset.model.equals(trimmed, ignoreCase = true) ||
                preset.device.equals(trimmed, ignoreCase = true)
        }
    }

    private data class ChassisTemplate(
        val brand: String,
        val manufacturer: String,
        val modelPrefix: String,
        val deviceCode: String,
        val board: String,
        val hardware: String,
        val socModel: String,
    )

    private val RANDOM_TEMPLATES = listOf(
        ChassisTemplate("OnePlus", "OnePlus", "CPH27", "OP60F5L1", "sun", "qcom", "SM8850"),
        ChassisTemplate("OnePlus", "OnePlus", "CPH26", "OP5D55L1", "sun", "qcom", "SM8750"),
        ChassisTemplate("google", "Google", "Pixel 9", "komodo", "komodo", "komodo", "Tensor G4"),
        ChassisTemplate("samsung", "samsung", "SM-S938", "pa3q", "sun", "qcom", "SM8750"),
    )

    private const val HEX_CHARS = "0123456789abcdef"

    /**
     * Generates a deterministic, realistic flagship [HardwareSpoofProfile] from [seed] so
     * each isolated ConcordeOS VM instance can adopt a unique, non-colliding hardware identity.
     */
    fun generateCustomRandomizedProfile(seed: Long): HardwareSpoofProfile {
        val rng = Random(seed)
        val template = RANDOM_TEMPLATES[rng.nextInt(RANDOM_TEMPLATES.size)]

        val numericSuffix = 10 + rng.nextInt(89)
        val resolvedModel = when (template.brand) {
            "google" -> "${template.modelPrefix} Pro"
            "samsung" -> "${template.modelPrefix}B"
            else -> "${template.modelPrefix}$numericSuffix"
        }
        val resolvedProduct = if (template.brand == "google") template.deviceCode else resolvedModel

        val buildMonth = 1 + rng.nextInt(11)
        val buildMonthStr = buildMonth.toString().padStart(2, '0')
        val buildNum = (100000 + rng.nextInt(899999)).toString()
        val buildId = "BP2A.26${buildMonthStr}05.00${1 + rng.nextInt(9)}"
        val fingerprint =
            "${template.brand}/$resolvedProduct/${template.deviceCode}:16/$buildId/$buildNum:user/release-keys"
        val securityPatch = "2026-$buildMonthStr-05"

        val serialBuilder = StringBuilder(16)
        repeat(16) {
            serialBuilder.append(HEX_CHARS[rng.nextInt(HEX_CHARS.length)])
        }
        val serial = serialBuilder.toString()

        return HardwareSpoofProfile(
            profileName = "Custom Randomized (${template.manufacturer} $resolvedModel)",
            brand = template.brand,
            manufacturer = template.manufacturer,
            model = resolvedModel,
            device = template.deviceCode,
            product = resolvedProduct,
            board = template.board,
            hardware = template.hardware,
            socModel = template.socModel,
            fingerprint = fingerprint,
            securityPatch = securityPatch,
            bootloaderSerial = serial,
        )
    }
}
