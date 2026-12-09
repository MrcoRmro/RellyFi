package com.sdm.music

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider

/** Esquinas redondeadas con radio fijo en px. Una instancia se puede compartir entre muchas vistas. */
class RoundedOutlineProvider(private val radiusPx: Float) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
    }
}

/** Ovalo/circulo del tamano de la vista (avatares). */
class OvalOutlineProvider : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        outline.setOval(0, 0, view.width, view.height)
    }
}

/** Instancias compartidas: evita crear un objeto anonimo por tarjeta/fila. Usar solo desde el hilo de UI. */
object SharedOutlines {
    val oval: ViewOutlineProvider = OvalOutlineProvider()
    val round20: ViewOutlineProvider = RoundedOutlineProvider(20f)
    private val cache = HashMap<Float, ViewOutlineProvider>()

    fun rounded(radiusPx: Float): ViewOutlineProvider =
        cache.getOrPut(radiusPx) { RoundedOutlineProvider(radiusPx) }
}
