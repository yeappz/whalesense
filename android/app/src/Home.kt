package com.whalesense.app

internal enum class Action { SCAN, SIGNALS, ALERTS, HISTORY, PROFILE, SETTINGS, SYSTEM, HELP }
internal enum class Stage { READY, WARMUP, LISTENING, HOLD, CHECK, RANGE, QUIET, NOISE, ERROR, STOPPED }

internal data class Screen(val stage:Stage, val title:String, val detail:String, val cm:Double?=null) {
    companion object {
        fun ready()=Screen(Stage.READY,"Ready to scan","Hold still and keep the volume low.")
        fun learn(count:Int)=Screen(Stage.WARMUP,"Setup · "+count+" of 8","Turn slightly, then hold still.")
        fun hearing()=Screen(Stage.LISTENING,"Listening","Keep the phone still.")
        fun hold()=Screen(Stage.HOLD,"Hold still","Scanning resumes when steady.")
        fun check()=Screen(Stage.CHECK,"Checking echo","Hold still for one more reading.")
        fun quiet()=Screen(Stage.QUIET,"No clear echo","Obstacles may still be nearby.")
        fun noisy()=Screen(Stage.NOISE,"Too noisy","A distance couldn’t be measured.")
        fun stopped()=Screen(Stage.STOPPED,"Stopped","Microphone off")
        fun range(cm:Double,repeat:Boolean):Screen {
            if(!cm.isFinite() || cm !in 50.0..301.0)return quiet()
            return Screen(Stage.RANGE,java.lang.String.format(java.util.Locale.US,"%.2f m",cm/100),
                if(repeat)"Repeated echo · Range only" else "Possible echo · Checking again",cm)
        }
    }
}

internal data class Reading(val time:Long,val stage:Stage,val cm:Double?,val repeated:Boolean) {
    fun encode()=listOf(time,stage.name,cm?:"",repeated).joinToString("|")
    companion object {
        fun parse(row:String):Reading?=runCatching {
            val f=row.split('|')
            require(f.size==4)
            val stage=Stage.valueOf(f[1])
            val cm=f[2].toDoubleOrNull()
            require(f[0].toLong()>0 && (cm==null && f[2].isEmpty() && stage!=Stage.RANGE ||
                cm!=null && cm in 50.0..301.0 && stage==Stage.RANGE))
            Reading(f[0].toLong(),stage,cm,f[3].toBooleanStrict())
        }.getOrNull()
    }
}
