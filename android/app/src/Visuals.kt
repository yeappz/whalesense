package com.whalesense.app

import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

internal class Skin(val night:Boolean=false,val contrast:Boolean=false){
    val dark=night || contrast
    private fun color(day:Long,dim:Long,bold:Int=Color.WHITE)=when{
        contrast -> bold
        night -> dim.toInt()
        else -> day.toInt()
    }
    val bg=color(0xfff5f8fd,0xff08141c,Color.BLACK)
    val card=color(0xffffffff,0xff10232d,Color.BLACK)
    val text=color(0xff11192c,0xfff5f9fa)
    val soft=color(0xff495a71,0xffbdccd6)
    val rule=color(0xffdce3ed,0xff35515e)
    val chip=color(0xffeef0ff,0xff233550,Color.BLACK)
    val violet=color(0xff5147cf,0xffb2b7ff,Color.YELLOW)
    val good=color(0xff067358,0xff6ae5cd,Color.YELLOW)
    val caution=color(0xff974504,0xffffd477,Color.YELLOW)
    val danger=color(0xffb32345,0xffffa8a4,Color.YELLOW)
    val primaryInk=if(contrast)Color.BLACK else Color.WHITE
    val action=if(contrast)Color.YELLOW else 0xff554dd6.toInt()
    val actionEnd=if(contrast)Color.YELLOW else 0xff475fce.toInt()
}

internal fun slab(fill:Int,radius:Int,edge:Int=0,weight:Int=1)=GradientDrawable().apply{
    setColor(fill);cornerRadius=radius.toFloat()
    if(edge!=0)setStroke(weight.coerceAtLeast(1),edge)
}

internal class Glyph(val name:String, val pixels:Int, color:Int,
                     private val tile:Int=0):Drawable(){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        this.color=color;strokeWidth=1.9f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
    }
    private val path=Path()
    init{setBounds(0,0,pixels,pixels)}
    override fun getIntrinsicWidth()=pixels
    override fun getIntrinsicHeight()=pixels
    private fun line(c:Canvas,x:Float,y:Float,a:Float,b:Float)=c.drawLine(x,y,a,b,p)
    override fun draw(c:Canvas){
        c.save()
        c.translate(bounds.left.toFloat(),bounds.top.toFloat())
        c.scale(bounds.width()/24f,bounds.height()/24f)
        p.style=Paint.Style.STROKE
        if(tile!=0){
            val fg=p.color;p.color=tile;p.style=Paint.Style.FILL
            c.drawRoundRect(0f,0f,24f,24f,6f,6f,p)
            p.color=fg;p.style=Paint.Style.STROKE
            c.scale(.65f,.65f,12f,12f)
        }
        path.reset()
        fun l(x:Float,y:Float,a:Float,b:Float)=line(c,x,y,a,b)
        fun dot(x:Float,y:Float,r:Float){p.style=Paint.Style.FILL;c.drawCircle(x,y,r,p);p.style=Paint.Style.STROKE}
        when(name){
            "menu"->for(i in 0..2)l(3f,6f+i*6f,21f,6f+i*6f)
            "play"->{p.style=Paint.Style.FILL_AND_STROKE;path.moveTo(5f,3f);path.lineTo(21f,12f);path.lineTo(5f,21f);path.close();c.drawPath(path,p)}
            "stop"->{p.style=Paint.Style.FILL;c.drawRoundRect(3f,3f,21f,21f,3f,3f,p)}
            "time"->{c.drawArc(3f,3f,21f,21f,186f,316f,false,p)
                l(2f,5f,2f,11f);l(2f,11f,8f,11f);l(12f,7f,12f,12f);l(12f,12f,16f,14f)}
            "help"->{c.drawCircle(12f,12f,10f,p);c.drawCircle(12f,12f,4f,p)
                repeat(4){l(15f,15f,19f,19f);c.rotate(90f,12f,12f)}}
            "scan"->{for(i in listOf(6,10)){val r=i.toFloat();c.drawArc(12-r,12-r,12+r,12+r,-23f,290f,false,p)}
                dot(12f,12f,2f);l(12f,12f,20f,4f)}
            "signal"->{dot(12f,12f,2f);repeat(2){for(r in listOf(6f,10f))c.drawArc(12-r,12-r,12+r,12+r,-46f,92f,false,p);c.rotate(180f,12f,12f)}}
            "alarm"->{path.moveTo(4f,17f);path.quadTo(6f,14f,6f,10f);path.cubicTo(6f,1f,18f,1f,18f,10f)
                path.quadTo(18f,14f,20f,17f);path.close();c.drawPath(path,p)
                c.drawArc(10f,18f,14f,22f,15f,150f,false,p);l(2f,7f,4f,3f);l(20f,3f,22f,7f)}
            "chart"->{path.moveTo(2f,13f);path.lineTo(6f,13f);path.lineTo(9f,4f)
                path.lineTo(15f,20f);path.lineTo(18f,11f);path.lineTo(22f,11f);c.drawPath(path,p)}
            "profile"->{c.drawCircle(12f,7f,4f,p);path.moveTo(4f,21f);path.cubicTo(4f,12f,20f,12f,20f,21f);c.drawPath(path,p)}
            "settings"->{c.drawCircle(12f,12f,7.9f,p);c.drawCircle(12f,12f,3.3f,p)
                repeat(8){p.strokeWidth=3f;l(12f,2f,12f,3.2f);c.rotate(45f,12f,12f)}}
            "system"->{c.drawRoundRect(4f,4f,20f,20f,4f,4f,p);l(7.5f,12f,10.5f,15f);l(10.5f,15f,16.5f,8.5f)}
            "back"->{l(15f,5f,8f,12f);l(8f,12f,15f,19f)}
            "next"->{l(9f,5f,16f,12f);l(16f,12f,9f,19f)}
        }
        c.restore()
    }
    override fun setAlpha(alpha:Int){p.alpha=alpha}
    override fun setColorFilter(filter:ColorFilter?){p.colorFilter=filter}
    @Deprecated("Required by Drawable")
    override fun getOpacity()=PixelFormat.TRANSLUCENT
}
