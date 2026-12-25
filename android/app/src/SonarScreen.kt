package com.whalesense.app

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.*
import android.view.accessibility.AccessibilityManager
import android.widget.*
import kotlin.math.roundToInt

internal class SonarScreen(private val ctx:Activity,private val skin:Skin,private val big:Boolean,
                          private val action:(Action)->Unit) {
    private val dm=ctx.resources.displayMetrics
    private fun dp(n:Int)=(dm.density*n).roundToInt()
    private fun sp(n:Int)=if(big)n*1.26f else n.toFloat()
    private fun params(top:Int=0)=LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(top)}
    private fun col()=LinearLayout(ctx).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(ctx).apply{gravity=Gravity.CENTER_VERTICAL}
    private fun label(t:String,size:Int,color:Int=skin.text,strong:Boolean=false)=TextView(ctx).apply{
        text=t;textSize=sp(size);setTextColor(color)
        if(strong)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        setLineSpacing(0f,1.04f)
    }
    private fun button(t:String,go:()->Unit)=Button(ctx).apply{
        text=t;setAllCaps(false);textSize=sp(16);setTextColor(skin.text)
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        minimumHeight=dp(50);minHeight=minimumHeight;minWidth=0;minimumWidth=0
        setPadding(dp(11),dp(8),dp(11),dp(8))
        setOnClickListener{go()}
    }
    private fun pressable(v:View,active:Boolean=false,radius:Int=15){
        val r=dp(radius)
        val bg=StateListDrawable()
        val normal=if(active)GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(skin.action,skin.actionEnd)).apply{
            cornerRadius=r.toFloat()
        }else slab(Color.TRANSPARENT,r)
        bg.addState(intArrayOf(android.R.attr.state_focused),
            slab(if(active)skin.action else skin.chip,r,if(active)skin.primaryInk else skin.violet,dp(2)))
        bg.addState(intArrayOf(),normal)
        v.background=RippleDrawable(ColorStateList.valueOf(if(active)0x41ffffff else 0x296e66ff),bg,slab(Color.WHITE,r))
    }
    private fun iconButton(icon:String,desc:String,go:()->Unit)=ImageButton(ctx).apply{
        setImageDrawable(Glyph(icon,dp(23),skin.text));contentDescription=desc
        pressable(this,false,24)
        setOnClickListener{go()}
    }
    private fun setTitle(btn:Button,name:String,icon:String,color:Int,size:Int){
        val t=SpannableString("   "+name)
        t.setSpan(ImageSpan(Glyph(icon,dp(size),color),ImageSpan.ALIGN_BASELINE),0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        btn.text=t;btn.contentDescription=name
    }
    private val root=col()
    private val scrolling=ScrollView(ctx).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
    private val body=col()
    val scope=SonarView(ctx,skin)
    private val main=button("Start"){action(Action.SCAN)}
    private val hint=label("",15,skin.soft)
    private val title=label("",22,skin.text,true)
    private val badge=ImageView(ctx)
    private val status=row()
    private val menu=iconButton("menu","Open menu"){drawer()}
    private val past=iconButton("time","Scan history"){action(Action.HISTORY)}
    private var last:Screen?=null
    var systemLabel="Mic off"
    var onHoldTip:()->Unit={}
    private var overlay:Dialog?=null
    var busy=false
        private set
    private val contrast=skin.contrast
    init {
        ctx.window.statusBarColor=skin.bg;ctx.window.navigationBarColor=skin.bg
        ctx.window.decorView.systemUiVisibility=if(skin.dark)0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root.setBackgroundColor(skin.bg)
        root.setPadding(dp(18),dp(6),dp(18),dp(6))
        val header=row()
        header.addView(menu,LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(label("Sonar Scan",21,skin.text,true),LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(3)})
        header.addView(past,LinearLayout.LayoutParams(dp(48),dp(48)))
        root.addView(header,params())
        body.addView(scope,LinearLayout.LayoutParams(-1,0,1f))
        status.background=slab(skin.card,dp(19),skin.rule,dp(1))
        status.elevation=dp(2).toFloat()
        status.setPadding(dp(16),dp(15),dp(14),dp(15))
        status.addView(badge,LinearLayout.LayoutParams(dp(42),dp(42)))
        val info=col()
        info.addView(title,params());info.addView(hint,params(2))
        status.addView(info,LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(13)})
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        body.addView(status,params(6))
        body.setPadding(dp(2),0,dp(2),dp(5))
        scrolling.addView(body)
        root.addView(scrolling,LinearLayout.LayoutParams(-1,0,1f))
        pressable(main,true,21)
        main.setTextColor(skin.primaryInk);main.minHeight=dp(76);main.textSize=sp(26)
        main.elevation=dp(3).toFloat()
        root.addView(main,params(10))
        val help=button("Hold for help"){
            val reader=ctx.getSystemService(Activity.ACCESSIBILITY_SERVICE) as AccessibilityManager
            if(reader.isTouchExplorationEnabled)action(Action.HELP) else onHoldTip()
        }
        help.setOnLongClickListener{action(Action.HELP);true}
        pressable(help);help.setTextColor(skin.soft)
        help.minHeight=dp(54);setTitle(help,"Hold for help","help",skin.soft,17)
        root.addView(help,params(3))
        running(false)
        show(Screen.ready())
        ctx.setContentView(root)
        protectControls(root)
    }
    fun running(value:Boolean){
        busy=value
        main.isEnabled=true
        setTitle(main,if(value)"Stop" else "Start",if(value)"stop" else "play",skin.primaryInk,22)
        for(v in listOf(menu,past)){v.isEnabled=!value;v.alpha=if(value && !contrast).45f else 1f}
        if(!value)scope.sweep(-1f)
    }
    fun stopping(){main.isEnabled=false;main.text="Stopping…";main.contentDescription=main.text;scope.sweep(-1f)}
    fun show(s:Screen){
        if(s==last)return
        last=s
        title.text=s.title;hint.text=s.detail
        title.textSize=sp(when{ s.cm!=null->29;s.title.length>17->19;else->22 })
        val alarm=s.stage==Stage.ERROR || s.stage==Stage.NOISE || s.stage==Stage.QUIET
        val hue=if(alarm)skin.caution else if(s.cm!=null)skin.good else skin.violet
        badge.background=slab(if(contrast)Color.BLACK else ((hue and 0xffffff) or 0x16000000),dp(13))
        badge.setImageDrawable(Glyph(if(alarm)"alarm" else if(s.stage==Stage.READY)"scan" else "signal",dp(26),hue))
        badge.scaleType=ImageView.ScaleType.CENTER
        scope.plot(s.cm)
        scrolling.post{if(status.bottom>scrolling.height)scrolling.scrollTo(0,(body.height-scrolling.height).coerceAtLeast(0))}
    }

    private fun panelDialog():Dialog {
        overlay?.dismiss()
        return Dialog(ctx,if(skin.dark)android.R.style.Theme_Material_Dialog_NoActionBar
            else android.R.style.Theme_Material_Light_Dialog_NoActionBar).also{ d->
            overlay=d
            d.window?.setBackgroundDrawableResource(android.R.color.transparent)
            d.setOnDismissListener{if(overlay==d)overlay=null}
        }
    }
    fun dismiss(){overlay?.dismiss()}
    fun drawer(){
        if(busy || overlay?.isShowing==true)return
        val d=panelDialog()
        val panel=col().apply{
            setPadding(dp(16),dp(22),dp(16),dp(12))
            val r=dp(26).toFloat()
            background=slab(skin.card,0).apply{cornerRadii=floatArrayOf(0f,0f,r,r,r,r,0f,0f)}
        }
        fun go(key:Action){d.dismiss();if(key!=Action.SCAN)action(key)}
        val card=col().apply{
            setPadding(dp(13),dp(14),dp(13),dp(12))
            background=slab(skin.card,dp(17),skin.rule,dp(1))
            elevation=dp(3).toFloat()
            isClickable=true;isFocusable=true
            setOnClickListener{go(Action.PROFILE)}
            contentDescription="WhaleSense. Open device profile"
            foreground=RippleDrawable(ColorStateList.valueOf(0x296e66ff),null,slab(Color.WHITE,dp(17)))
        }
        val identity=row()
        identity.addView(ImageView(ctx).apply{setImageResource(ctx.applicationInfo.icon)},LinearLayout.LayoutParams(dp(42),dp(42)))
        val words=col()
        words.addView(label("WhaleSense",17,skin.text,true))
        words.addView(label("On this device",13,skin.soft))
        identity.addView(words,LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(10)})
        identity.addView(ImageView(ctx).apply{setImageDrawable(Glyph("next",dp(17),skin.soft))})
        card.addView(identity,params())
        fun divider()=View(ctx).apply{setBackgroundColor(skin.rule)}
        card.addView(divider(),LinearLayout.LayoutParams(-1,dp(1)).apply{topMargin=dp(13)})
        card.addView(label("SONAR",12,skin.text,true).apply{
            background=slab(skin.chip,dp(8));setPadding(dp(8),dp(4),dp(9),dp(4))
            setCompoundDrawables(Glyph("signal",dp(17),skin.violet),null,null,null)
            compoundDrawablePadding=dp(6)
        },LinearLayout.LayoutParams(-2,-2).apply{topMargin=dp(11)})
        panel.addView(card,params())
        panel.addView(label("MODULES",12,skin.soft,true).apply{letterSpacing=.09f;setPadding(dp(4),0,0,0)},params(24))
        fun item(key:Action,t:String,icon:String,hue:Int){
            val selected=key==Action.SCAN
            val entry=row().apply{
                isClickable=true;isFocusable=true;isSelected=selected
                contentDescription=if(key==Action.SYSTEM)"System status. "+systemLabel else t
                minimumHeight=dp(56);setPadding(dp(8),dp(8),dp(8),dp(8))
                pressable(this,selected,15);if(selected)elevation=dp(4).toFloat()
                setOnClickListener{go(key)}
            }
            val fg=if(selected)skin.primaryInk else skin.text
            val chip=if(selected || contrast)0 else hue
            val artwork=Glyph(icon,dp(if(chip!=0)34 else 25),if(chip==0)fg else Color.WHITE,chip)
            entry.addView(ImageView(ctx).apply{setImageDrawable(artwork);scaleType=ImageView.ScaleType.CENTER},
                LinearLayout.LayoutParams(dp(35),dp(35)))
            entry.addView(label(t,16,fg,true),LinearLayout.LayoutParams(0,-2,1f).apply{leftMargin=dp(10)})
            if(key==Action.SYSTEM && !big && dm.widthPixels/dm.density>=345){
                entry.addView(label(systemLabel,11,if(systemLabel=="Ready")skin.good else skin.soft,true).apply{
                    setPadding(dp(7),dp(4),dp(7),dp(4))
                    background=slab(if(systemLabel=="Ready" && !skin.dark)0xffd9f9ed.toInt() else skin.chip,dp(11))
                })
            }
            panel.addView(entry,params(if(selected)10 else 4))
        }
        item(Action.SCAN,"Sonar Scan","scan",skin.action)
        item(Action.SIGNALS,"Signals","signal",0xff0aab87.toInt())
        item(Action.ALERTS,"Alerts","alarm",0xffe94662.toInt())
        item(Action.HISTORY,"Analytics & History","chart",0xff8955db.toInt())
        panel.addView(Space(ctx),LinearLayout.LayoutParams(-1,dp(18),1f))
        panel.addView(divider(),LinearLayout.LayoutParams(-1,dp(1)))
        item(Action.PROFILE,"Profile","profile",0xffe99a1a.toInt())
        item(Action.SETTINGS,"Settings","settings",0xff168bd0.toInt())
        item(Action.SYSTEM,"System status","system",0xff688098.toInt())
        val frame=ScrollView(ctx).apply{isFillViewport=true;addView(panel)}
        d.setTitle("WhaleSense menu");d.setContentView(frame);protectControls(frame)
        d.setCanceledOnTouchOutside(true)
        d.window?.apply{
            setLayout(minOf(if(big)dp(380) else dp(332),(dm.widthPixels*(if(big).9f else .78f)).roundToInt()),-1)
            setGravity(Gravity.START)
            setDimAmount(if(skin.dark).35f else .095f)
            setWindowAnimations(ctx.resources.getIdentifier("DrawerSlide","style",ctx.packageName))
        }
        d.show()
    }
    fun sheet(name:String,note:String,rows:List<Pair<String,()->Unit>>){
        val d=panelDialog()
        val box=col().apply{
            setPadding(dp(20),dp(14),dp(20),dp(16))
            background=slab(skin.card,dp(21),skin.rule,dp(1))
        }
        val header=row()
        header.addView(iconButton("back","Back to menu"){d.dismiss();drawer()},LinearLayout.LayoutParams(dp(48),dp(48)))
        header.addView(label(name,20,skin.text,true),LinearLayout.LayoutParams(0,-2,1f))
        box.addView(header,params())
        val inner=col()
        if(note.isNotEmpty())inner.addView(label(note,16,skin.soft).apply{
            setPadding(dp(4),dp(10),dp(4),dp(17));setLineSpacing(0f,1.19f)
        },params())
        for((t,run) in rows){
            inner.addView(View(ctx).apply{setBackgroundColor(skin.rule)},LinearLayout.LayoutParams(-1,dp(1)))
            val entry=button(t){d.dismiss();run()}.apply{
                textSize=sp(17);minHeight=dp(56);gravity=Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(4),dp(10),dp(4),dp(10))
                pressable(this)
                if(t.startsWith("Clear"))setTextColor(skin.danger)
                setCompoundDrawables(null,null,Glyph("next",dp(18),skin.soft),null)
            }
            inner.addView(entry,params())
        }
        box.addView(ScrollView(ctx).apply{addView(inner)},LinearLayout.LayoutParams(-1,-2,1f))
        val exit=button("Close"){d.dismiss()}
        pressable(exit,true);exit.setTextColor(skin.primaryInk)
        box.addView(exit,params(10))
        d.setTitle(name);d.setContentView(box)
        d.window?.apply{setDimAmount(.43f);setLayout(minOf(dm.widthPixels-dp(22),dp(520)),-2)}
        d.show()
    }
    fun help(contact:Boolean,compose:()->Unit,closed:()->Unit){
        val d=panelDialog()
        val page=col().apply{
            setBackgroundColor(Color.BLACK);gravity=Gravity.CENTER
            setPadding(dp(18),dp(28),dp(18),dp(26))
        }
        val call=col().apply{gravity=Gravity.CENTER}
        call.addView(label("Please help me",40,Color.YELLOW,true).apply{
            gravity=Gravity.CENTER
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        },params())
        call.addView(label("I need assistance.",23,Color.WHITE).apply{gravity=Gravity.CENTER},params(12))
        page.addView(ScrollView(ctx).apply{isFillViewport=true;addView(call)},LinearLayout.LayoutParams(-1,0,1f))
        page.addView(label("This screen does not contact anyone.",15,Color.WHITE).apply{gravity=Gravity.CENTER},params(12))
        if(contact)page.addView(button("Open text draft",compose).apply{setTextColor(Color.WHITE);pressable(this)},params(8))
        page.addView(button("End help"){d.dismiss()}.apply{
            minHeight=dp(74);textSize=sp(22);setTextColor(Color.BLACK);background=slab(Color.YELLOW,dp(18))
        },params(12))
        d.setContentView(page);protectControls(page);d.setTitle("Please help me")
        d.window?.apply{setLayout(-1,-1);addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
        d.setOnDismissListener{overlay=null;closed()}
        d.show()
    }
}
