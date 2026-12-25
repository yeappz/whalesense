package com.whalesense.app

import com.whalesense.data.*
import kotlin.math.*

fun main(){
    check(runCatching { EchoNet.prepare { error("No model") } }.exceptionOrNull() is EchoNet.Unavailable)
    check(runCatching { EchoNet.prepare { ByteArray(36803) } }.exceptionOrNull() is EchoNet.Unavailable)
    val folder = checkNotNull(System.getenv("WHALESENSE_MODEL_DIR"))
    EchoNet.prepare { java.io.File(folder,EchoNet.ASSET).readBytes() }
    check(EchoNet.status.endsWith("Ready"))
    val votes = Array(15) { FloatArray(781) }
    for (row in 0..4) votes[3*row][220] = 1f
    check(EchoNet.support(votes,220)==0f)
    for (row in 0..2) votes[3*row+1][220] = 0.9f
    check(EchoNet.support(votes,220)==0f)
    votes[10][220] = 0.85f
    check(EchoNet.support(votes,220)==0.85f)
    check(EchoNet.support(votes,330)==0f)
    println("WS98 checksum, missing model, band and block rejection passed")
    val dsp=WhaleCalibrator
    val pairs=listOf(12000 to 16000,16000 to 20000,18000 to 21000)
    fun band(f0:Int,f1:Int,cm:Int,count:Int):Profile {
        val wave=DoubleArray(4800*(count+2)+24000)
        val delay=(cm/dsp.CM).roundToInt()
        for(k in 1..count)for(i in 0 until 192) {
            val t=i/48000.0
            val w=.5-.5*cos(2*PI*i/191)
            val x=round(11000*w*sin(2*PI*(f0*t+(f1-f0)*t*t/.008)))
            val j=k*4800+480+i
            wave[j]=x
            if(cm>0)wave[j+delay]=round(.02*x)
        }
        return dsp.profile(wave,f0,f1,count)
    }
    fun run(cm:Int,n:Int=12)=pairs.map{(l,h)->band(l,h,cm,n)}
    val empty=run(0)
    val sense=AutoSense()
    repeat(8){i->sense.feed(empty,i*40f,0)}
    check(sense.cals.size==3)
    check(sense.feed(empty,0f,0).cm==null)
    check(EchoNet.status.endsWith("Unconfirmed"))
    println("Eight-view setup and no-echo control passed")
    // A broad artificial residual can fool a peak threshold without resembling a chirp.
    val diffuse = empty.map { p ->
        val re = DoubleArray(841) { i -> p.re[i]+if(i<140) 0.0 else 0.0018*exp(-0.5*((i-280)/50.0).pow(2)) }
        Profile(re,p.im,List(4) { Profile(re,p.im) })
    }
    val raw = dsp.decide(diffuse,sense.cals,emptyList())
    check(raw.state == "confirmed" && abs(checkNotNull(raw.distanceCm)-100)<1)
    check(EchoNet.evaluate(diffuse,sense.cals,emptyList()).distanceCm == null)
    println("WS98 rejected a broad residual that passed the physical threshold")
    for(cm in listOf(100,200)){
        val x=run(cm)
        val y=run(cm,24)
        val a=sense.feed(x,0f,0)
        val b=sense.feed(y,0f,0)
        check(EchoNet.status.endsWith("Supported"))
        val checkFrame=EchoNet.evaluate(x, sense.cals, listOf(cm.toDouble()))
        check(checkFrame.distanceCm == null)
        val uncorroborated=listOf(x[0],empty[1],empty[2])
        check(EchoNet.evaluate(uncorroborated,sense.cals,emptyList()).distanceCm == null)
        val agree=Agree()
        check(agree.feed(a.cm,0f,0,a.weak)?.sure!=true)
        val seen=checkNotNull(agree.feed(b.cm,0f,0,b.weak))
        check(seen.sure && abs(seen.cm-cm)<1)
        println("Synthetic "+cm+" cm, 12 then 24 chirps per band, repeated range "+seen.cm)
        val contaminated=AutoSense()
        repeat(8){i->contaminated.feed(if(i<5)x else empty,i*40f,0)}
        val gone=contaminated.feed(empty,0f,0)
        println("Removed echo after 5/8 contaminated references, range="+gone.cm)
        check(gone.cm==null)
    }
    val tmp=java.io.File.createTempFile("manual-test",".bin")
    try{
        java.io.DataOutputStream(tmp.outputStream().buffered()).use{o->
            (sense.cals+sense.cals[1]).forEach{q->listOf(q.refRe,q.refIm,q.sigma).forEach{a->a.forEach{o.writeDouble(it)}}}
            o.writeDouble(0.0);o.writeInt(0);o.writeBoolean(false);o.writeInt(1)
        }
        val saved=checkNotNull(ManualProfile.load(tmp))
        check(abs(checkNotNull(saved.evaluate(run(100,40)).cm)-100)<1)
        tmp.writeBytes(byteArrayOf(1))
        check(ManualProfile.load(tmp)==null)
        println("Stationary profile, 40-chirp replay and truncated profile checks passed")
    }finally{tmp.delete()}
    val a=Agree()
    check(a.feed(100.0,0f,0,true)==null)
    check(a.feed(100.0,30f,0)?.sure==false)
    check(a.feed(100.0,30f,1)?.sure==false)
    check(a.feed(null,30f,1)==null)
    check(a.feed(100.0,30f,1)?.sure==false)
    check(a.feed(117.0,30f,1)?.sure==false)
    check(a.feed(120.0,30f,1)?.sure==true)
    val failure=runCatching{dsp.profile(DoubleArray(91200),16000,20000,12)}.exceptionOrNull()
    check(failure is IllegalArgumentException && failure.message.orEmpty().contains("did not clearly hear"))
    for(s in listOf(Screen.ready(),Screen.hold(),Screen.quiet(),Screen.noisy(),Screen.stopped(),Screen.learn(3)))check(s.cm==null)
    for(cm in listOf(-1.0,49.0,Double.NaN,Double.POSITIVE_INFINITY))check(Screen.range(cm,true).cm==null)
    check(Screen.range(150.0,true).title=="1.50 m")
    for(r in listOf(Reading(1,Stage.RANGE,105.0,true),Reading(3,Stage.QUIET,null,false)))check(Reading.parse(r.encode())==r)
    for(line in listOf("broken","1|RANGE|NaN|true","None","1|QUIET|128.0|true"))check(Reading.parse(line)==null)
    println("Silent microphone, motion, agreement, range display, history and invalid entries passed")
}
