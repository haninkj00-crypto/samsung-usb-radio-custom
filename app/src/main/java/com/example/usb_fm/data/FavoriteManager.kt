package com.example.usb_fm.data

import android.content.Context
import android.content.SharedPreferences

class FavoriteManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("favorites", Context.MODE_PRIVATE)

    fun getFavorites(): List<Double> {
        val favString = prefs.getString("favorite_list", "") ?: ""
        if (favString.isEmpty()) return emptyList()
        return favString.split(",").mapNotNull { it.toDoubleOrNull() }
    }

    fun addFavorite(freq: Double) {
        val current = getFavorites().toMutableList()
        if (!current.contains(freq)) {
            current.add(freq)
            saveFavorites(current)
        }
    }

    fun removeFavorite(freq: Double) {
        val current = getFavorites().toMutableList()
        if (current.remove(freq)) {
            saveFavorites(current)
        }
    }

    fun isFavorite(freq: Double): Boolean {
        return getFavorites().contains(freq)
    }

    private fun saveFavorites(list: List<Double>) {
        val favString = list.joinToString(",")
        prefs.edit().putString("favorite_list", favString).apply()
    }
}
