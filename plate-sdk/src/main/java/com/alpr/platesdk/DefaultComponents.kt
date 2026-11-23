package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.BitmapFactory

internal class ByteArrayBitmapDecoder : ImageDecoder {
    override fun decode(imageBytes: ByteArray): Bitmap? {
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
    }
}

internal class FullImagePlateDetector : PlateDetector {
    override suspend fun detect(bitmap: Bitmap): PlateDetection {
        val centerX = bitmap.width / 2
        val centerY = (bitmap.height * 0.60f).toInt()
        val plateWidth = (bitmap.width * 0.84f).toInt()
        val plateHeight = (bitmap.height * 0.24f).toInt()
        val halfW = plateWidth / 2
        val halfH = plateHeight / 2

        val left = (centerX - halfW).coerceIn(0, bitmap.width)
        val top = (centerY - halfH).coerceIn(0, bitmap.height)
        val right = (centerX + halfW).coerceIn(0, bitmap.width)
        val bottom = (centerY + halfH).coerceIn(0, bitmap.height)

        return PlateDetection(
            boundingBox = PlateBox(left, top, right, bottom),
            confidence = 0.62f
        )
    }
}
