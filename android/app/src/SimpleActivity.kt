package com.whalesense.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.util.AtomicFile
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.EditText
import android.widget.Toast
import com.whalesense.data.*
import java.io.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlin.math.abs

class SimpleActivity : Activity(){
    private val prefs by lazy { getSharedPreferences("sonar-ui",MODE_PRIVATE) }
    private val helpPrefs by lazy { getSharedPreferences("help",MODE_PRIVATE) }
    private val ui=Handler(Looper.getMainLooper())
    private val volume by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val motor by lazy { getSystemService(VIBRATOR_SERVICE) as? Vibrator }
    private val reader get()=(getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled
    private val cache by lazy { AtomicFile(File(filesDir,"auto.bin")) }
    private val sense=AutoSense()
    private lateinit var motion:Motion
    private lateinit var rec:WhaleRecorder
    private lateinit var screen:SonarScreen
    private var voice:TextToSpeech?=null
    private var voiceReady=false
    private var lastWords=""
    private var helping=false
    private var foreground=false
    private var pending=false
    private var worker:Thread?=null
    private var result=Screen.ready()
    private var displayKey=""
    private var manual:ManualProfile?=null
    private val displayMode get()=listOf("night","contrast","large").joinToString { option(it).toString() }
    private var signalReport="No readings yet"
    private var lastProgress=-1
    @Volatile private var running=false
    @Volatile private var session=0
    private fun option(k:String,def:Boolean=false)=prefs.getBoolean(k,def)
    private fun allowed()=checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    private fun setup(){
        displayKey=displayMode
        screen=SonarScreen(this,Skin(option("night"),option("contrast")),option("large"),::select)
        screen.onHoldTip={
            if(running)toast("Hold to stop scanning and show a help request.")
            else dialog().setTitle("Show a help request?").setMessage("Someone nearby can read the screen. Nothing is sent automatically.")
                .setPositiveButton("Show"){_,_->openHelp()}.setNegativeButton("Cancel",null).show()
        }
        refresh();screen.show(result)
    }
    private fun refresh(){screen.systemLabel=when{
        !allowed()->"Mic off"
        volume.getStreamVolume(AudioManager.STREAM_MUSIC)==0->"Muted"
        result.stage==Stage.ERROR->"Check"
        else->"Ready"
    }}
    private fun dialog()=AlertDialog.Builder(this,if(option("night") || option("contrast"))android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        volumeControlStream=AudioManager.STREAM_MUSIC
        motion=Motion(this){}
        rec=WhaleRecorder(this)
        rec.cancelled={ !running }
        load()
        setup()
        initVoice()
    }
    private fun initVoice(){
        if(voice!=null || !option("speech",true) || reader)return
        voice=TextToSpeech(applicationContext){status->
            ui.post{
                val v=voice ?:return@post
                if(status==TextToSpeech.SUCCESS){
                    val list=v.voices.orEmpty().filter{!it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()}
                    val offline=list.firstOrNull{it.locale==Locale.US} ?:list.firstOrNull{it.locale.language=="en"}
                    voiceReady=offline!=null && v.setVoice(offline)==TextToSpeech.SUCCESS
                }
            }
        }
    }
    private fun speak(t:String){
        if(option("speech",true) && !reader && voiceReady && t!=lastWords){
            lastWords=t;voice?.speak(t,TextToSpeech.QUEUE_FLUSH,null,"sonar")
        }
    }
    private fun buzz(vararg pattern:Long){
        if(option("buzz",true) && motor?.hasVibrator()==true)
            runCatching{motor?.vibrate(VibrationEffect.createWaveform(pattern,-1))}
    }
    private fun toast(t:String)=Toast.makeText(this,t,Toast.LENGTH_SHORT).show()
    private fun show(s:Screen){result=s;screen.show(s);refresh()}
    private fun select(key:Action){
        if(helping)return
        if(key != Action.SCAN && key != Action.HELP && (worker != null || pending))return
        when(key){
            Action.HELP -> openHelp()
            Action.SCAN -> toggle()
            Action.SIGNALS -> screen.sheet("Signals",signalReport,
                listOf("Microphone & scans" to {tools("Signals")},"Test recordings" to {tools("Test recordings")}))
            Action.HISTORY -> history()
            Action.ALERTS -> screen.sheet("Alerts",
                "A possible echo is checked again. Shorter distances use more pulses. No echo can still mean an obstacle.",
                listOf("Voice & vibration" to {options(true)},"Help contact" to {contact()},"Show help screen" to {openHelp()}))
            Action.PROFILE -> screen.sheet("Profile",profileText()+"\nStored on this device.",
                listOf("Calibration" to {tools("Calibration")},"Saved places" to {tools("Places")},"Teach with feedback" to {tools("Teach")}))
            Action.SETTINGS -> options(false)
            Action.SYSTEM -> {
                val status=listOf("WhaleSense 1.10",EchoNet.status, "Microphone access  ·  "+if(allowed())"Allowed" else "Off",
                    "Media volume  ·  "+volume.getStreamVolume(AudioManager.STREAM_MUSIC)+" / "+volume.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                    "Heading sensor  ·  "+if(motion.hasHeading)"Available" else "Unavailable",
                    "Offline speech  ·  "+when{reader->"Screen reader";voiceReady && option("speech",true)->"Ready";else->"Off"},
                    profileText()).joinToString("\n")
                screen.sheet("System status",status+"\n\nExperimental range from 0.5 to 3 m. Echoes can be missed. Do not use this to decide where to walk.",
                    listOf("Signals" to {select(Action.SIGNALS)},"Settings" to {options(false)}))
            }
        }
    }
    private fun profileText()=when{
        manual!=null->"Manual profile ready"
        sense.cals.isNotEmpty()->"Automatic profile ready"
        sense.learned>0->"Setup · "+sense.learned+" of 8 views"
        else->"Start a scan to learn the phone’s sound."
    }
    private fun tools(panel:String){
        if(!running && worker==null)startActivity(Intent(this,MainActivity::class.java).putExtra("panel",panel))
    }
    private fun options(alerts:Boolean){
        val opts=if(alerts)listOf("speech" to "Speak results","buzz" to "Vibrate")
            else listOf("night" to "Night mode","large" to "Larger text","contrast" to "High contrast",
                "keys" to "Volume up starts or stops a scan")
        val checked=BooleanArray(opts.size){option(opts[it].first,alerts)}
        dialog().setTitle(if(alerts)"Voice & vibration" else "Settings")
            .setMultiChoiceItems(opts.map{it.second}.toTypedArray(),checked){_,i,v->checked[i]=v}
            .setPositiveButton("Save"){_,_->
                val edit=prefs.edit()
                for(i in opts.indices)edit.putBoolean(opts[i].first,checked[i])
                edit.apply()
                if(alerts){
                    if(!option("speech",true))voice?.stop() else initVoice()
                }else setup()
            }.setNegativeButton("Cancel",null).show()
    }
    private fun contact(){
        val field=EditText(this).apply{
            inputType=InputType.TYPE_CLASS_PHONE;hint="Phone number"
            setText(helpPrefs.getString("number",""));filterTouchesWhenObscured=true
        }
        val a=dialog().setTitle("Help contact").setView(field)
            .setMessage("Help can open a draft in Messages. You decide whether to send it. No location is added.")
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null)
            .setNeutralButton("Remove"){_,_->helpPrefs.edit().remove("number").remove("where").apply()}.show()
        a.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val number=field.text.toString().filterNot{it in " -()"}
            if(!number.matches(Regex("[+]?[0-9]{7,15}")))field.error="Check the number"
            else {helpPrefs.edit().putString("number",number).remove("where").apply();a.dismiss()}
        }
    }
    private fun openHelp(){
        if(helping || !foreground || pending)return
        if(running)halt()
        helping=true
        val n=helpPrefs.getString("number","").orEmpty()
        screen.help(n.matches(Regex("[+]?[0-9]{7,15}")),{
            val draft=Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",n,null))
                .putExtra("sms_body","I need assistance. Please call me.")
            try {startActivity(draft)}catch(e:Exception){toast("Messaging unavailable. Nothing sent.")}
        },{helping=false;voice?.stop();motor?.cancel();lastWords=""})
        if(worker==null)helpSignal()
    }
    private fun helpSignal(){
        if(!helping || !foreground)return
        lastWords="";speak("Please help me. I need assistance.")
        buzz(0,200,100,200,100,200,300,500)
    }
    private fun entries()=prefs.getString("history","").orEmpty().lineSequence().mapNotNull(Reading::parse).take(50).toList()
    private fun store(r:Reading){
        prefs.edit().putString("history",(listOf(r)+entries()).take(50).joinToString("\n"){it.encode()}).apply()
    }
    private fun history(){
        val items=entries()
        val ranges=items.count{it.cm!=null}
        val repeats=items.count{it.repeated}
        val format=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT)
        val report=if(items.isEmpty())"No readings saved yet. Results stay on this phone."
        else items.size.toString()+" readings · "+ranges+" estimates\n"+repeats+" repeated echoes\n\n"+
            items.joinToString("\n\n"){r->
                format.format(Date(r.time))+"\n"+when{
                    r.cm!=null->String.format(Locale.US,"%.2f m",r.cm/100)+if(r.repeated)" · Repeated" else " · Possible"
                    r.stage==Stage.NOISE->"Too noisy"
                    r.stage==Stage.CHECK->"Awaiting confirmation"
                    else->"No clear echo"
                }
            }
        val actions=mutableListOf<Pair<String,()->Unit>>()
        if(items.isNotEmpty())actions.add("Clear history" to {
            dialog().setTitle("Clear scan history?").setMessage("Calibration and saved recordings will stay.")
                .setPositiveButton("Clear"){_,_->prefs.edit().remove("history").apply()}
                .setNegativeButton("Cancel",null).show()
        })
        screen.sheet("Analytics & History",report,actions)
    }
    private fun readManual(){
        manual=ManualProfile.load(File(filesDir,"calibration2.bin"))
        manual?.let{rec.locked=it.source}
    }
    private fun toggle(){
        if(running){halt();return}
        if(!foreground || worker!=null || pending || helping)return
        if(!allowed()){
            pending=true;requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),1);return
        }
        if(!motion.hasHeading)readManual()
        if(!motion.hasHeading && manual==null && sense.cals.isEmpty()){
            dialog().setTitle("Set up without a heading sensor")
                .setMessage("Use a stationary calibration in open space. Keep the volume low and steady.")
                .setPositiveButton("Calibration"){_,_->tools("Calibration")}.setNegativeButton("Cancel",null).show()
            return
        }
        if(volume.getStreamVolume(AudioManager.STREAM_MUSIC)==0){
            show(Screen(Stage.ERROR,"Volume muted","Set a low media volume to scan."));return
        }
        session++;val id=session
        running=true;screen.running(true);lastWords="";lastProgress=-1
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buzz(0,140)
        show(Screen.hearing())
        rec.progress={hz,pct->
            val b=if(hz==12000)0 else if(hz==16000)1 else 2
            val q=b*100+pct
            if(q!=lastProgress){lastProgress=q;post(id){screen.scope.sweep(q/300f)}}
        }
        worker=Thread({loop(id)},"sonar-scan").also{it.start()}
    }
    private fun halt(){
        running=false;voice?.stop();motor?.cancel()
        screen.stopping()
    }
    private fun post(id:Int,work:()->Unit)=ui.post{
        if(id==session && running && foreground && !isDestroyed)work()
    }
    private fun finishWorker(id:Int,error:Screen?){
        if(session!=id || isDestroyed)return
        val cancelled=!running
        running=false;worker=null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen.running(false)
        val s=if(cancelled)Screen.stopped() else error?:Screen.stopped()
        show(s)
        if(helping){helpSignal();return}
        if(foreground){
            if(cancelled)buzz(0,100,80,260) else buzz(0,600)
            speak(s.title+". "+s.detail)
        }
    }
    private fun analyse(id:Int,agree:Agree,count:Int):Boolean {
        val began=System.currentTimeMillis()
        val yaw=motion.heading
        val steps=motion.steps
        val run=rec.captureRaw(count).map{(band,x)->
            if(!running)throw CancellationException()
            WhaleCalibrator.profile(x,band.first,band.second,count)
        }
        if(!running)throw CancellationException()
        val turned=abs((motion.heading-yaw+540f)%360f-180f)>15f
        if(steps!=motion.steps || motion.movedSince(began) || turned){
            agree.feed(null,yaw,steps)
            post(id){screen.scope.sweep(-1f);show(Screen.hold())}
            return false
        }
        val noise=run.map{it.noise}.sorted()[1]>.003
        val readyBefore=manual!=null || sense.cals.isNotEmpty()
        val out=if(noise)null else manual?.evaluate(run) ?: sense.feed(run,yaw,steps)
        val seen=agree.feed(out?.cm,yaw,steps,out?.weak==true)
        val s=when{
            noise->Screen.noisy()
            out==null->Screen.quiet()
            out.learning && !motion.hasHeading ->Screen(Stage.WARMUP,"Heading unavailable","Stop and use Profile → Calibration for a manual scan.")
            out.learning->Screen.learn(sense.learned)
            !readyBefore->Screen(Stage.WARMUP,"Setup complete","Hold still for the first reading.")
            seen!=null->Screen.range(seen.cm,seen.sure)
            out.cm!=null->Screen.check()
            else->Screen.quiet()
        }
        if(!running)throw CancellationException()
        if(!noise && manual==null && sense.cals.isNotEmpty())save()
        val labels=listOf("12–16","16–20","18–21")
        val report=run.mapIndexed{i,p->labels[i]+" kHz   ·   "+String.format(Locale.US,"%.2f%%",p.noise*100)}.joinToString("\n")
        val repeated=seen?.sure==true && s.cm!=null
        val stamp=System.currentTimeMillis()
        post(id){
            screen.scope.sweep(-1f)
            signalReport="Background relative to the chirp\n\n"+report+"\n\n"+count+" chirps sent per band"
            show(s)
            if(s.stage in listOf(Stage.RANGE,Stage.CHECK,Stage.QUIET,Stage.NOISE))store(Reading(stamp,s.stage,s.cm,repeated))
            when{
                s.cm!=null->{
                    val beats=if(s.cm<100)3 else if(s.cm<170)2 else 1
                    buzz(*LongArray(beats*2){if(it==0)0L else if(it%2==1)260L else 140L})
                    speak((if(repeated)"Repeated echo. " else "Possible echo. ")+s.cm.toInt()+" centimetres.")
                }
                s.stage==Stage.NOISE->{buzz(0,480,200,480);speak(s.title)}
                s.stage==Stage.WARMUP->{buzz(0,40,130,40);speak(s.detail)}
                else->{buzz(0,40);speak(s.title+". "+s.detail)}
            }
        }
        if(out?.learning==true && motion.hasHeading){
            while(running && motion.steps==steps && abs((motion.heading-yaw+540f)%360f-180f)<25f)
                Thread.sleep(100)
        }
        return out?.cm!=null && seen?.sure!=true
    }
    private fun loop(id:Int){
        var fault:Screen?=null
        var agree=Agree()
        var longer=false
        var retries=0
        try{
            EchoNet.prepare { assets.open(EchoNet.ASSET).use { it.readBytes() } }
            while(running){
                repeat(29){if(!running)throw CancellationException();Thread.sleep(50)}
                while(running && voice?.isSpeaking==true)Thread.sleep(100)
                if(!running)break
                if(!motion.still){
                    agree=Agree();longer=false
                    post(id){show(Screen.hold())}
                    continue
                }
                try{
                    longer=analyse(id,agree,if(manual!=null)40 else if(longer)24 else 12)
                    retries=0
                }catch(e:CancellationException){break}
                catch(e:EchoNet.Unavailable){throw e}
                catch(e:Exception){
                    if(!running)break
                    agree=Agree();longer=false;rec.locked=-1
                    val detail=when{
                        e.message?.contains("clipping")==true->"Lower the media volume."
                        e.message?.contains("silence")==true->"No mic signal. Close other audio apps."
                        e is IOException->"Couldn’t save the local profile."
                        e.message=="Profile changed"->"Check the volume or recalibrate."
                        else->"Keep the speaker and mic clear."
                    }
                    if(++retries>=2){fault=Screen(Stage.ERROR,"Scan stopped",detail);break}
                    post(id){screen.scope.sweep(-1f);show(Screen(Stage.ERROR,"Retrying",detail))}
                }
            }
        }catch(e:EchoNet.Unavailable){fault=Screen(Stage.ERROR,"Scan stopped","EchoNet unavailable. Check the app build.")}
        catch(e:Exception){fault=Screen(Stage.ERROR,"Scan stopped","Check the microphone and speaker.")}
        finally{ui.post{finishWorker(id,fault)}}
    }
    private fun save(){
        val stream=cache.startWrite()
        try{
            val o=DataOutputStream(stream.buffered())
            sense.cals.forEach{c->listOf(c.refRe,c.refIm,c.sigma).forEach{a->a.forEach{o.writeDouble(it)}}}
            o.writeInt(rec.locked);o.flush()
            cache.finishWrite(stream)
        }catch(e:Exception){cache.failWrite(stream);throw e}
    }
    private fun load(){
        try{
            DataInputStream(cache.openRead().buffered()).use{i->
                fun arr()=DoubleArray(WhaleCalibrator.L){i.readDouble().also{check(it.isFinite())}}
                val all=List(3){Calibration(arr(),arr(),arr().also{a->check(a.all{it>0})})}
                val source=i.readInt()
                check(i.read()==-1)
                if(source==android.media.MediaRecorder.AudioSource.UNPROCESSED || source==android.media.MediaRecorder.AudioSource.MIC){
                    rec.locked=source;sense.cals=all
                }
            }
        }catch(_:FileNotFoundException){}
        catch(_:Exception){result=Screen(Stage.ERROR,"Profile unreadable","Start to learn a new profile.")}
    }
    override fun onKeyDown(code:Int,e:KeyEvent):Boolean{
        if(code==KeyEvent.KEYCODE_VOLUME_UP && option("keys")){
            if(e.repeatCount==0){if(helping)screen.dismiss() else toggle()}
            return true
        }
        return super.onKeyDown(code,e)
    }
    override fun onKeyUp(code:Int,e:KeyEvent):Boolean{
        if(code==KeyEvent.KEYCODE_VOLUME_UP && option("keys"))return true
        return super.onKeyUp(code,e)
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,grants:IntArray){
        super.onRequestPermissionsResult(code,permissions,grants)
        if(code!=1)return
        if(!allowed()){pending=false;show(Screen(Stage.ERROR,"Microphone off","Allow microphone access to scan."))}
        else if(foreground && pending){pending=false;toggle()}
    }
    override fun onResume(){
        super.onResume()
        foreground=true
        if(!motion.hasHeading && worker==null)readManual()
        if(displayMode!=displayKey)setup()
        motion.start();refresh()
        if(pending && allowed()){pending=false;toggle()}
    }
    override fun onPause(){
        foreground=false
        if(running)halt()
        motion.stop();voice?.stop();motor?.cancel()
        super.onPause()
    }
    override fun onDestroy(){
        session++;running=false;screen.dismiss();voice?.shutdown();voice=null
        ui.removeCallbacksAndMessages(null);super.onDestroy()
    }
}
