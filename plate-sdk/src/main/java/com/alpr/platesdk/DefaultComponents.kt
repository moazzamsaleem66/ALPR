package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect

internal class ByteArrayBitmapDecoder : ImageDecoder {
    override fun decode(imageBytes: ByteArray): Bitmap? {
        return BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
    }
}

internal class FullImagePlateDetector : PlateDetector {
    override suspend fun detect(bitmap: Bitmap): PlateDetection {
        return PlateDetection(
            boundingBox = Rect(0, 0, bitmap.width, bitmap.height),
            confidence = 0.35f
        )
    }
}
