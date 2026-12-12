package es.clanpeques.playback

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.widget.TextClock
import android.widget.TextView

/**
 * Texto de una línea con contorno negro de 2 píxeles hacia fuera, legible también sobre fondos
 * claros. Dibuja el mismo layout dos veces (trazo y relleno) sin cambiar el color del TextView,
 * para no provocar redibujados.
 */
class OutlinedTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    TextView(context, attrs) {
    override fun onDraw(canvas: Canvas) = drawOutlined(this, canvas)
}

/** Reloj con la hora actual y el mismo contorno que [OutlinedTextView]. */
class OutlinedTextClock @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    TextClock(context, attrs) {
    override fun onDraw(canvas: Canvas) = drawOutlined(this, canvas)
}

// Un trazo centrado de 4 px deja 2 px visibles por fuera del texto.
private const val OUTLINE_STROKE_PX = 4f
private const val OUTLINE_COLOR = 0xFF000000.toInt()

private fun drawOutlined(view: TextView, canvas: Canvas) {
    val text = view.layout ?: return
    val p = view.paint
    val fill = view.currentTextColor
    canvas.save()
    canvas.translate(view.compoundPaddingLeft.toFloat(), view.extendedPaddingTop.toFloat())
    p.style = Paint.Style.STROKE
    p.strokeWidth = OUTLINE_STROKE_PX
    p.strokeJoin = Paint.Join.ROUND
    p.color = OUTLINE_COLOR
    text.draw(canvas)
    p.style = Paint.Style.FILL
    p.color = fill
    text.draw(canvas)
    canvas.restore()
}
