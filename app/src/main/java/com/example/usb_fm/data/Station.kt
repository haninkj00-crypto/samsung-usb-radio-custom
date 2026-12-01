package com.example.usb_fm.data

data class Station(
    val frequency: Double,
    val name: String,
    val lat: Double,
    val lon: Double,
    val powerKw: Double
)

data class RadioDatabase(
    val stations: List<Station>
)