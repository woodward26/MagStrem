package com.magstrem.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * QR (ZXing, Apache-2.0). Callers put only addresses and short-lived codes in it, never a lasting credential.
 *
 * Always dark modules on its own white tile with a quiet zone, whatever the theme: phone cameras need a light
 * background around the code, and on a black theme (OLED) black modules alone would be invisible.
 */
@Composable
fun QrCode(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    }
    Canvas(modifier.testTag("qr-code")) {
        val cell = size.minDimension / (matrix.width + 2 * QUIET_MODULES)
        val inset = cell * QUIET_MODULES
        drawRoundRect(Color.White, size = Size(size.minDimension, size.minDimension), cornerRadius = androidx.compose.ui.geometry.CornerRadius(cell * 1.5f))
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(inset + x * cell, inset + y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/** White border around the code, in modules (the standard asks for 4; 2 scans reliably and keeps the code larger). */
private const val QUIET_MODULES = 2
