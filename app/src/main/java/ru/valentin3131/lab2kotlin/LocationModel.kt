package ru.valentin3131.lab2kotlin

import com.google.gson.annotations.SerializedName

data class LocationModel(
    @SerializedName("id") val id: String,
    @SerializedName("latitude") val latitude: Double,
    @SerializedName("longitude") val longitude: Double,
    @SerializedName("updatedAt") val updatedAt: String
)