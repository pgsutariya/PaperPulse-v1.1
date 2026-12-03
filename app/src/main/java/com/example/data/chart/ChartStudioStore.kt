package com.example.data.chart

import com.example.domain.chart.ChartDrawing
import com.example.domain.scripting.LipiScriptEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared session store synchronizing user-authored Lipi scripts and chart drawing objects
 * between Lipi Script Studio and the GoCharting Open-Source Chart screen.
 */
@Singleton
class ChartStudioStore @Inject constructor() {

    private val _activeLipiSource = MutableStateFlow(LipiScriptEngine.TEMPLATES.first().source)
    val activeLipiSource: StateFlow<String> = _activeLipiSource.asStateFlow()

    private val _drawingsBySymbol = MutableStateFlow<Map<String, List<ChartDrawing>>>(emptyMap())
    val drawingsBySymbol: StateFlow<Map<String, List<ChartDrawing>>> = _drawingsBySymbol.asStateFlow()

    /** Updates the active Lipi script source shared across studio and chart screens. */
    fun updateLipiSource(source: String) {
        _activeLipiSource.value = source
    }

    /** Adds a drawing to [symbol]. */
    fun addDrawing(symbol: String, drawing: ChartDrawing) {
        val key = symbol.uppercase()
        _drawingsBySymbol.update { map ->
            val current = map[key].orEmpty()
            map + (key to (current + drawing))
        }
    }

    /** Removes a drawing by [drawingId] from [symbol]. */
    fun removeDrawing(symbol: String, drawingId: String) {
        val key = symbol.uppercase()
        _drawingsBySymbol.update { map ->
            val current = map[key].orEmpty().filterNot { it.id == drawingId }
            map + (key to current)
        }
    }

    /** Clears all drawings for [symbol]. */
    fun clearDrawings(symbol: String) {
        val key = symbol.uppercase()
        _drawingsBySymbol.update { map -> map - key }
    }
}
