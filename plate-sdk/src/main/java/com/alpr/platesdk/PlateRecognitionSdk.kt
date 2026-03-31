package com.alpr.platesdk

import android.graphics.Bitmap

interface PlateRecognitionSdk {
    suspend fun recognize(bitmap: Bitmap): PlateResult
    suspend fun scanPlate(imageBytes: ByteArray): PlateResult
}
