package com.whalesense.app

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

internal class SonarView(context:Context,private val skin:Skin):View(context){
    private val d=resources.displayMetrics.density
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect=RectF()
    private val rows=listOf("1 m","2 m","3 m")
    private val swatches=if(skin.contrast)intArrayOf(Color.WHITE,Color.WHITE,Color.WHITE)
        else if(skin.night)intArrayOf(0xff367d99.toInt(),0xff388c78.toInt(),0xff6d76c4.toInt())
        else intArrayOf(0xff88c9ea.toInt(),0xff89d9c5.toInt(),0xffadb0f5.toInt())
    private val sweep=SweepGradient(0f,0f,intArrayOf(0x006760ed,0x006760ed,0x136760ed,0x4c6760ed),floatArrayOf(0f,.80f,.87f,1f))
    private var glow:Shader?=null
    private var unit=0f
    private var liveRange:Double?=null
    private var fraction=-1f
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO; minimumHeight=(158*d).toInt() }
    fun plot(cm:Double?){liveRange=cm;invalidate()}
    fun sweep(f:Float){fraction=f;invalidate()}
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int) {
        if(min(w,h)<=0)return
        unit=min(w*.149f,h*.135f)
        glow=RadialGradient(0f,0f,unit*3.3f,
            if(skin.night)0xff183b45.toInt() else 0xffe5ebff.toInt(),skin.bg, Shader.TileMode.CLAMP)
    }
    private fun brush(color:Int,width:Float=0f){
        p.color=color;p.style=if(width==0f)Paint.Style.FILL else Paint.Style.STROKE;p.strokeWidth=width*d
    }
    override fun onDraw(c:Canvas){
        if(unit<=0f)return
        c.save()
        c.translate(width/2f,height/2f)
        val r=unit*3
        if(!skin.contrast){brush(Color.WHITE);p.shader=glow;c.drawPaint(p);p.shader=null}
        brush(if(skin.contrast)skin.rule else if(skin.night)0xff223d4a.toInt() else 0xffdde3ef.toInt(),.85f)
        c.drawCircle(0f,0f,unit*3.58f,p);c.drawCircle(0f,0f,unit*4.14f,p)
        for(i in 1..3){
            if(!skin.contrast){brush((swatches[i-1] and 0xffffff) or 0x14000000,6f);c.drawCircle(0f,0f,i*unit,p)}
            brush(swatches[i-1],1.32f);c.drawCircle(0f,0f,i*unit,p)
        }
        if(fraction>=0f){
            c.save()
            c.rotate(360*fraction-90)
            if(!skin.contrast){brush(Color.WHITE);p.shader=sweep;c.drawCircle(0f,0f,r,p);p.shader=null}
            brush(skin.violet,1.5f);c.drawLine(0f,0f,r,0f,p)
            brush(skin.violet);c.drawCircle(r,0f,3.8f*d,p)
            c.restore()
        }
        liveRange?.let{
            val distance=(unit*it/100).toFloat()
            val color=if(skin.contrast)Color.YELLOW else if(skin.night)0xff65e8c9.toInt() else 0xff00896c.toInt()
            brush((color and 0xffffff) or 0x25000000,9f);c.drawCircle(0f,0f,distance,p)
            brush(color,2.8f);c.drawCircle(0f,0f,distance,p)
        }
        val center=min(unit*.45f,27*d)
        if(unit>d*33){
            p.textAlign=Paint.Align.CENTER
            p.textSize=min(13*d,unit*.27f)
            rows.forEachIndexed{i,t->
                val y=-unit*(i+1)
                rect.set(-16*d,y-8*d,16*d,y+8*d)
                brush(skin.bg);c.drawRoundRect(rect,6*d,6*d,p)
                brush(skin.soft);c.drawText(t,0f,y+p.textSize*.34f,p)
            }
        }
        brush(0x215f59eb);c.drawCircle(0f,0f,center+6*d,p)
        brush(skin.card);c.drawCircle(0f,0f,center,p)
        brush(skin.violet,2f);c.drawCircle(0f,0f,center,p)
        brush(skin.violet);c.drawCircle(0f,0f,center*.31f,p)
        brush(skin.violet,1.4f);c.drawCircle(0f,0f,center*.58f,p)
        c.restore()
    }
}
