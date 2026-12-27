package com.danieldappa.batterydetective

import android.content.ContentValues
import android.content.Context
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.content.Intent
import android.database.sqlite.SQLiteOpenHelper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val Bg = Color(0xFF101A20)
private val CardBg = Color(0xFF1B2A32)
private val Mint = Color(0xFF39D6A3)
private val Muted = Color(0xFF9CB0B8)
private val Warm = Color(0xFFFFC56D)

data class Reading(val level:Int,val status:Int,val plugged:Int,val mv:Int,val temp:Int,val ua:Int?,val uah:Int?,val time:Long) {
    val charging get() = status == 2 || status == 5
    val state get() = when(status) { 2 -> "Charging"; 3 -> "Discharging"; 4 -> "Connected · not charging"; 5 -> "Fully charged"; else -> "Unknown" }
    val ma get() = ua?.let { abs(it)/1000.0 }
    val watts get() = ma?.let { it*mv/1_000_000.0 }
}
class LogDb(c:Context):SQLiteOpenHelper(c,"battery_detective.db",null,1) {
    override fun onCreate(db:android.database.sqlite.SQLiteDatabase) {
        db.execSQL("CREATE TABLE samples(id INTEGER PRIMARY KEY,time INTEGER,level INTEGER,ua INTEGER,mv INTEGER,temp INTEGER,status INTEGER,uah INTEGER)")
    }
    override fun onUpgrade(db:android.database.sqlite.SQLiteDatabase,o:Int,n:Int) {}
    fun save(r:Reading) {
        val v=ContentValues().apply { put("time",r.time);put("level",r.level);r.ua?.let{put("ua",it)};put("mv",r.mv);put("temp",r.temp);put("status",r.status);r.uah?.let{put("uah",it)} }
        writableDatabase.insert("samples",null,v)
    }
    fun recent():List<String> {
        val a=mutableListOf<String>()
        readableDatabase.rawQuery("SELECT time,level,status FROM samples ORDER BY time DESC LIMIT 60",null).use { c ->
            while(c.moveToNext()) {
                val t=SimpleDateFormat("MMM d · HH:mm",Locale.getDefault()).format(Date(c.getLong(0)))
                val s=when(c.getInt(2)){2->"Charging";3->"Discharging";5->"Full";else->"Other"}
                a.add("$t     ${c.getInt(1)}%     $s")
            }
        }; return a
    }
    fun csv():String {
        val b=StringBuilder("time,level_percent,current_mA,voltage_V,temperature_C,status,charge_mAh\n")
        readableDatabase.rawQuery("SELECT time,level,ua,mv,temp,status,uah FROM samples ORDER BY time",null).use { c ->
            while(c.moveToNext()) {
                val t=SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(Date(c.getLong(0)))
                val current=if(c.isNull(2)) "" else "%.2f".format(Locale.US,abs(c.getLong(2))/1000.0)
                val charge=if(c.isNull(6)) "" else "%.1f".format(Locale.US,c.getLong(6)/1000.0)
                val state=when(c.getInt(5)){2->"Charging";3->"Discharging";5->"Full";else->"Other"}
                b.append("$t,${c.getInt(1)},$current,${c.getInt(3)/1000.0},${c.getInt(4)/10.0},$state,$charge\n")
            }
        }; return b.toString()
    }
}
class MainActivity:ComponentActivity() {
    private lateinit var db:LogDb
    override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState); db=LogDb(this); setContent { App(db) } }
    override fun onDestroy(){ db.close();super.onDestroy() }
}
private fun sample(ctx:Context,bm:BatteryManager):Reading {
    val i=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level=i?.getIntExtra(BatteryManager.EXTRA_LEVEL,0)?:0
    val scale=i?.getIntExtra(BatteryManager.EXTRA_SCALE,100)?:100
    val ua=runCatching{bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)}.getOrNull()?.takeIf{it!=Int.MIN_VALUE}
    val uah=runCatching{bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)}.getOrNull()?.takeIf{it!=Int.MIN_VALUE && it>=0}
    return Reading(if(scale>0) level*100/scale else 0,i?.getIntExtra(BatteryManager.EXTRA_STATUS,0)?:0,
        i?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)?:0,i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE,0)?:0,
        i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)?:0,ua,uah,System.currentTimeMillis())
}
@Composable fun App(db:LogDb) {
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val bm=remember{ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager}
    var r by remember{mutableStateOf(sample(ctx,bm))}
    var points by remember{mutableStateOf(listOf<Reading>())}
    var history by remember{mutableStateOf(db.recent())}
    var page by remember{mutableIntStateOf(0)}
    var info by remember{mutableStateOf(false)}
    var alertAt by remember { mutableIntStateOf(80) }
    var alertShown by remember { mutableStateOf(false) }
    var lastStatus by remember { mutableIntStateOf(r.status) }
    var sessionStart by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var sessionStartLevel by remember { mutableIntStateOf(r.level) }
    var sessionSummary by remember { mutableStateOf("No completed session yet") }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->if(uri!=null)runCatching{ctx.contentResolver.openOutputStream(uri)?.use{it.write(db.csv().toByteArray())}}}
    LaunchedEffect(Unit) {
        var last=0L
        while(true) {
            r=sample(ctx,bm)
            if (r.status != lastStatus) {
                val elapsed = (System.currentTimeMillis() - sessionStart) / 60000
                sessionSummary = "${if(lastStatus == 2) "Charging" else "Discharging"} session: $sessionStartLevel% → ${r.level}% · ${elapsed} min"
                sessionStart = System.currentTimeMillis()
                sessionStartLevel = r.level
                lastStatus = r.status
            }
            if (r.level < alertAt) alertShown = false
            points=(points+r).takeLast(60)
            if(System.currentTimeMillis()-last>=60_000){db.save(r);history=db.recent();last=System.currentTimeMillis()}
            delay(1000)
        }
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=Mint,background=Bg,surface=CardBg,onSurface=Color.White)) {
        Scaffold(containerColor=Bg,bottomBar={
            NavigationBar(containerColor=CardBg) {
                NavigationBarItem(selected=page==0,onClick={page=0},icon={Icon(Icons.Default.BatteryChargingFull,null)},label={Text("Overview")})
                NavigationBarItem(selected=page==1,onClick={page=1},icon={Icon(Icons.Default.History,null)},label={Text("History")})
            }
        }) { pad ->
            if(page==0) Overview(r,points,Modifier.padding(pad),{info=true},{export.launch("battery-detective-log.csv")}, alertAt, { alertAt = it }, sessionSummary)
            else History(history,Modifier.padding(pad),{export.launch("battery-detective-log.csv")})
        }
        if(info) AlertDialog(onDismissRequest={info=false},title={Text("Reading accuracy")},text={Text("Current and charge-counter data depend on your phone's battery hardware. Android may report unavailable, delayed or smoothed values. Battery health is not universally exposed, so this version does not invent a health percentage. Logs stay on this phone unless you export them.")},confirmButton={TextButton(onClick={info=false}){Text("Got it")}})
    }
}
@Composable fun Overview(r:Reading,points:List<Reading>,mod:Modifier,onInfo:()->Unit,onExport:()->Unit,alertAt:Int,onAlertAt:(Int)->Unit,sessionSummary:String) {
    LazyColumn(mod.padding(horizontal=18.dp).fillMaxSize(),verticalArrangement=Arrangement.spacedBy(14.dp),contentPadding=PaddingValues(top=22.dp,bottom=24.dp)) {
        item { Row(verticalAlignment=Alignment.CenterVertically) { Column(Modifier.weight(1f)){Text("BATTERY DETECTIVE",color=Mint,fontWeight=FontWeight.Bold);Text("Your battery, decoded.",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)};IconButton(onClick=onInfo){Icon(Icons.Default.Info,null,tint=Muted)};IconButton(onClick=onExport){Icon(Icons.Default.Share,null,tint=Muted)} } }
        item { Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(26.dp)){Row(Modifier.fillMaxWidth().padding(20.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(126.dp),contentAlignment=Alignment.Center){Canvas(Modifier.fillMaxSize()){drawArc(Color(0xFF34464E),-90f,360f,false,style=Stroke(12.dp.toPx(),cap=StrokeCap.Round));drawArc(Mint,-90f,3.6f*r.level,false,style=Stroke(12.dp.toPx(),cap=StrokeCap.Round))};Column(horizontalAlignment=Alignment.CenterHorizontally){Text("${r.level}%",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold);Text("BATTERY",color=Muted)}}
            Spacer(Modifier.width(18.dp));Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)){Text(r.state,color=Mint,fontWeight=FontWeight.Bold);Text(if(r.plugged==0)"Running on battery" else "External power connected",color=Muted);Text("Voltage  ${if(r.mv>0)"%.3f V".format(Locale.US,r.mv/1000.0) else "—"}");Text("Temperature  ${"%.1f".format(Locale.US,r.temp/10.0)} °C")}
        }}}
        item { Text("LIVE ELECTRICAL READINGS",color=Muted,fontWeight=FontWeight.Bold);Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Metric("Current",r.ma?.let{"%.0f mA".format(Locale.US,it)}?:"Unavailable",if(r.charging)"Into battery" else "From battery",Modifier.weight(1f),Mint);Metric("Power",r.watts?.let{"%.2f W".format(Locale.US,it)}?:"Unavailable","Estimated from V × I",Modifier.weight(1f),Warm)};Spacer(Modifier.height(9.dp));Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){Metric("Charge counter",r.uah?.let{"%.0f mAh".format(Locale.US,it/1000.0)}?:"Unavailable","Fuel-gauge reading",Modifier.weight(1f),Color.White);Metric("Battery health","Not rated","Needs reliable capacity baseline",Modifier.weight(1f),Warm)} }
        item { Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(22.dp)){Column(Modifier.padding(16.dp)){Text("LIVE BATTERY TREND",color=Muted,fontWeight=FontWeight.Bold);Spacer(Modifier.height(12.dp));if(points.size>1)Canvas(Modifier.fillMaxWidth().height(76.dp)){val min=points.minOf{it.level}.toFloat();val max=points.maxOf{it.level}.toFloat();val range=(max-min).coerceAtLeast(1f);val path=Path();points.forEachIndexed{idx,p->val x=size.width*idx/(points.size-1).toFloat();val y=size.height-(p.level-min)/range*size.height;if(idx==0)path.moveTo(x,y)else path.lineTo(x,y)};drawPath(path,Mint,style=Stroke(3.dp.toPx(),cap=StrokeCap.Round))}else Text("Collecting samples…",color=Muted);Text("Refreshes approximately every second while open.",color=Muted,style=MaterialTheme.typography.bodySmall)} } }
        item {
            Text("SESSION INSIGHTS",color=Mint,fontWeight=FontWeight.Bold)
            Card(
    colors = CardDefaults.cardColors(containerColor = CardBg),
    shape = RoundedCornerShape(18.dp)
) {
    Column(
        Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(sessionSummary, color = Color.White, fontWeight = FontWeight.SemiBold)

        val tempC = r.temp / 10.0
        val currentMa = r.ma
        val chargeCounter = r.uah

        Text(
            if (tempC >= 42.0)
                "⚠ Battery temperature is high. Stop intensive use and let the phone cool."
            else
                "Temperature status: ${if (tempC >= 38.0) "Warm" else "Normal"}",
            color = if (tempC >= 42.0) Warm else Muted
        )

        Text(
            "Runtime estimate: ${
                if (currentMa != null && currentMa > 0 && chargeCounter != null)
                    "%.1f hours (rough estimate)".format(
                        Locale.US,
                        (chargeCounter / 1000.0) / currentMa
                    )
                else
                    "Collecting reliable capacity/current data"
            }",
            color = Muted
        )

        Text("Low-battery alert threshold", color = Color.White, fontWeight = FontWeight.SemiBold)

        var slider by remember(alertAt) {
            mutableFloatStateOf(alertAt.toFloat())
        }

        Slider(
            value = slider,
            onValueChange = { slider = it },
            valueRange = 10f..50f,
            steps = 7,
            onValueChangeFinished = { onAlertAt(slider.toInt()) }
        )
    }
}
                    Text("Alert setting: ${alertAt}%",color=Mint)
                }
            }
        }
        item { Text("HEALTH INSIGHT",color=Mint,fontWeight=FontWeight.Bold);Text("Android does not expose true battery health consistently. We'll only show an estimated health score when the phone provides enough trustworthy capacity data. A true health estimate needs a design-capacity baseline and repeated full-charge capacity observations.",color=Muted) }
    }
}
@Composable fun Metric(title:String,value:String,note:String,modifier:Modifier,color:Color) {
    Card(modifier,colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(20.dp)){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){Text(title,color=Muted,style=MaterialTheme.typography.labelMedium);Text(value,color=color,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold);Text(note,color=Muted,style=MaterialTheme.typography.bodySmall)}}
}
@Composable fun History(rows:List<String>,mod:Modifier,onExport:()->Unit) {
    Column(mod.padding(18.dp).fillMaxSize()){Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("YOUR BATTERY HISTORY",color=Mint,fontWeight=FontWeight.Bold);Text("Charging & discharge log",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)};IconButton(onClick=onExport){Icon(Icons.Default.Share,null,tint=Muted)}};Spacer(Modifier.height(12.dp));Text("One saved sample per minute while the app is open.",color=Muted);Spacer(Modifier.height(12.dp));if(rows.isEmpty())Text("No history yet. Keep the app open to start logging.",color=Muted);LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)){items(rows){row->Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(14.dp)){Text(row,Modifier.fillMaxWidth().padding(15.dp))}}}}
}
