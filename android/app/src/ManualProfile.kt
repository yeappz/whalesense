package com.whalesense.app

import com.whalesense.data.*
import java.io.DataInputStream
import java.io.File

/** The stationary calibration uses four complex reference profiles. */
internal class ManualProfile private constructor(
    private val refs:List<Calibration>, private val correction:Double,
    private val veto:List<Double>, val source:Int
){
    fun evaluate(p:List<Profile>):AutoSense.Out{
        check(WhaleCalibrator.drift(p,refs)<=0.35){"Profile changed"}
        val r=EchoNet.evaluate(p,refs,veto)
        val d=r.distanceCm?.plus(correction)?.takeIf{it in 50.0..301.0}
        return AutoSense.Out(false,d,weak=r.state=="possible")
    }
    companion object{
        fun load(file:File):ManualProfile? {
            if(!file.isFile)return null
            return runCatching{
                DataInputStream(file.inputStream().buffered()).use{i->
                    fun array()=DoubleArray(WhaleCalibrator.L){i.readDouble().also{check(it.isFinite())}}
                    val data=List(4){Calibration(array(),array(),array())}
                    check(data.take(3).all{q->q.sigma.all{it>0}})
                    val offset=i.readDouble().also{check(it.isFinite())}
                    val veto=List(i.readInt().also{check(it in 0..100)}){i.readDouble().also{check(it.isFinite())}}
                    i.readBoolean()
                    val source=i.readInt()
                    check(source==1 || source==9)
                    check(i.read()==-1)
                    ManualProfile(data.take(3),offset,veto,source)
                }
            }.getOrNull()
        }
    }
}
