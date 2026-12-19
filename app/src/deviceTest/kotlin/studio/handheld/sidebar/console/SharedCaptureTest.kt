package studio.handheld.sidebar.console
import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.*
import java.nio.ByteOrder
import kotlin.math.*
import android.net.Uri
import android.os.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.*

class SharedCaptureTest{
 private val inst=InstrumentationRegistry.getInstrumentation();private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime;private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T{var result:T?=null;var error:Throwable?=null;inst.runOnMainSync{try{result=block()}catch(t:Throwable){error=t}};error?.let{throw it};@Suppress("UNCHECKED_CAST")return result as T}
 private fun shell(c:String)=FileInputStream(auto.executeShellCommand(c).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun value(id:String)=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
 private fun waitFor(ms:Long=20000,test:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(test))return;SystemClock.sleep(70)};assertTrue("Timeout ${state()}",main(test))}
 private fun call(id:String,op:String="set",args:JSONObject=JSONObject(),caller:String="official.core"):JSONObject{val latch=CountDownLatch(1);var result:Any?=null;var error:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/$id","operation" to op,"arguments" to args)){v,e->result=v;error=e;latch.countDown()}};assertTrue(latch.await(25,TimeUnit.SECONDS));error?.let{throw it};return result as JSONObject}
 private fun log(name:String,v:Any){File(ctx.getExternalFilesDir(null),"shared-$name.json").writeText(v.toString())}
 private fun shot(name:String){auto.takeScreenshot().also{b->File(ctx.getExternalFilesDir(null),"shared-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Before fun setup(){auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val services=shell("settings get secure enabled_accessibility_services");try{shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"));SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $services")}}
  waitFor{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
  waitFor{value("channel").optBoolean("connected")};shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(500)
 }

 private var original:JSONObject?=null
 private val testPackage="local.odin.validation"
 private val target get()=obj("sourcePackage" to testPackage)
 private fun state()=obj("scale" to UpscaleSession.snapshot(),"fg" to FrameSession.snapshot(),"rec" to RecorderSession.snapshot())
 private fun capture()=RecorderSession.snapshot().getJSONObject("capture")
 private fun note(tag:String){
  log(tag,state())
  android.util.Log.i("SharedCaptureTest","$tag ${capture()}")
 }
 private fun remember(){
  original=RecorderSession.snapshot()
  call("recorder","configure",obj("source" to "强化后","resolution" to "720p","fps" to 60,"codec" to "H.264",
    "systemAudio" to false,"mic" to false,"floatingTimer" to false))
 }
 private fun quiet()=RecorderService.instance==null && FrameGeneration.instance==null && UpscaleService.instance==null
 @After fun cleanup(){
  if(!::r.isInitialized)return
  for(id in listOf("recorder","framegen","upscale"))runCatching{call(id,"stop")}
  waitFor{quiet()}
  original?.let{it.put("fps",it.getInt("requestedFps"));call("recorder","configure",it)}
  shell("am start -W -n studio.handheld.sidebar/.MainActivity")
  assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"))
 }
 private fun validation(){
  shell("am start -W -n local.odin.validation/.MainActivity")
  waitFor{SidebarService.instance?.actualForeground==testPackage}
 }
 private fun grantOnce(){
  val end=SystemClock.uptimeMillis()+24000
  while(SystemClock.uptimeMillis()<end){
   if(SharedCapture.activeId()!=0L)return
   if(FrameSession.phase=="failed"||UpscaleSession.phase=="failed"||RecorderSession.state=="error")fail(state().toString())
   val root=auto.rootInActiveWindow
   if(root?.packageName?.toString()=="com.android.systemui" &&
      shell("dumpsys activity activities | grep topResumedActivity").contains("MediaProjection",true)){
    for(label in listOf("开始","立即开始","Start now"))root.findAccessibilityNodeInfosByText(label).forEach{
     if(it.isClickable && it.text?.toString()==label)it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
   }
   SystemClock.sleep(180)
  }
  fail("Capture did not start ${state()}")
 }
 private fun onlyDisplay(id:Long){
  assertEquals(id,SharedCapture.activeId())
  val displays=shell("dumpsys display").lines().filter{it.contains("DisplayDeviceInfo{")&&it.contains("Odin Shared Capture")}
  assertEquals(displays.toString(),1,displays.size)
  assertFalse(shell("dumpsys activity activities").lines().any{it.contains("mResumedActivity")&&it.contains("MediaProjection")})
 }
 private fun verifyVideo(tag:String,width:Int=1280,height:Int=720){
  waitFor{RecorderService.instance==null}
  val file=checkNotNull(RecorderSession.lastFile)
  assertTrue(file.getString("name").startsWith("Odin_"))
  val video=Uri.parse(file.getString("uri"))
  val m=MediaMetadataRetriever()
  try{
   m.setDataSource(ctx,video)
   val duration=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
   assertTrue("duration $duration",duration>1000)
   if(file.optBoolean("hasAudio"))assertEquals("yes",m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
   val frame=checkNotNull(m.getFrameAtTime(duration*500,MediaMetadataRetriever.OPTION_CLOSEST))
   assertEquals(width,frame.width);assertEquals(height,frame.height)
   val colors=mutableSetOf<Int>()
   for(x in 0 until frame.width step 9)for(y in 0 until frame.height step 9)colors.add(frame.getPixel(x,y))
   assertTrue("blank video",colors.size>=3)
   File(ctx.getExternalFilesDir(null),"shared-$tag.png").outputStream().use{frame.compress(Bitmap.CompressFormat.PNG,100,it)}
   frame.recycle()
   log(tag,obj("video" to file,"durationMs" to duration,"uniqueSampledColors" to colors.size))
  }finally{m.release()}
  call("recorder","deleteFile",obj("uri" to video.toString()))
 }
 @Test fun combineAndDetach(){
  remember()
  call("upscale","configure",obj("algorithm" to "SGSR","lowResolution" to false))
  call("upscale","start",target)
  grantOnce()
  waitFor{UpscaleSession.phase=="paused"}
  val id=SharedCapture.activeId()
  note("standby")
  call("framegen","start",target.put("backend","WFG").put("multiplier",2))
  waitFor{FrameGeneration.running}
  assertTrue(FrameGeneration.paused)
  validation()
  waitFor{capture().optLong("generatedOutputFrames")>10}
  note("wfg-scaled")
  call("recorder","start")
  waitFor{RecorderSession.recording() && RecorderSession.videoFrames>30 && FrameSession.snapshot().optBoolean("outputReady")}
  SystemClock.sleep(1600)
  onlyDisplay(id);note("three")
  assertTrue(capture().getLong("recordedEnhanced")>20)
  assertEquals("超分 + 补帧",capture().getString("recordingTap"))
  call("recorder","configure",obj("source" to "原始"))
  waitFor{capture().optLong("recordedOriginal")>20}
  note("raw");assertTrue(FrameGeneration.running)
  call("recorder","configure",obj("source" to "强化后"))
  call("framegen","configure",obj("backend" to "LSFG","multiplier" to 2))
  val first=capture().getLong("generatedOutputFrames")
  waitFor{capture().optLong("generatedOutputFrames")>first+30 && FrameSession.snapshot().optBoolean("outputReady")}
  note("lsfg")
  main{SidebarService.instance!!.toggleConsole()}
  waitFor{FrameGeneration.paused && UpscaleSession.paused && capture().optString("recordingTap")=="原始"}
  note("sidebar")
  main{SidebarService.instance!!.toggleConsole()}
  waitFor{!FrameGeneration.paused && !UpscaleSession.paused && capture().optString("recordingTap")=="超分 + 补帧"}
  call("upscale","stop")
  waitFor{UpscaleService.instance==null && capture().optString("recordingTap")=="补帧"}
  onlyDisplay(id);note("remove-first")
  call("framegen","stop")
  waitFor{FrameGeneration.instance==null && capture().optString("recordingTap")=="原始"}
  onlyDisplay(id);note("recording-only")
  call("recorder","stop")
  verifyVideo("combo-mp4")
  assertEquals(0L,SharedCapture.activeId())
  note("released")
 }
 @Test fun recordingFirst(){
  remember();validation()
  call("recorder","start");grantOnce()
  waitFor{RecorderSession.videoFrames>12}
  waitFor{SidebarService.instance?.actualForeground==testPackage}
  val id=SharedCapture.activeId()
  call("framegen","start",target)
  waitFor{capture().optString("recordingTap")=="补帧"}
  call("upscale","start",target.put("algorithm","FSR"))
  waitFor{capture().optString("recordingTap")=="超分 + 补帧"}
  SystemClock.sleep(1500)
  onlyDisplay(id);note("reverse")
  call("recorder","stop");verifyVideo("reverse-mp4")
  onlyDisplay(id)
  call("framegen","stop")
  waitFor{FrameGeneration.instance==null && UpscaleSession.outputFps>0}
  onlyDisplay(id);note("scale-only")
  call("framegen","start",target)
  waitFor{FrameGeneration.running};onlyDisplay(id)
  call("recorder","start");waitFor{RecorderSession.videoFrames>15}
  SystemClock.sleep(1500)
  main{
   val field=RecorderService::class.java.getDeclaredField("projection").apply{isAccessible=true}
   (field.get(RecorderService.instance) as android.media.projection.MediaProjection).stop()
  }
  waitFor{quiet()};verifyVideo("revoked-mp4");note("revoked")
  assertEquals(0L,SharedCapture.activeId())
 }

 private fun rms(file:JSONObject):JSONObject{
  val ex=MediaExtractor();ex.setDataSource(ctx,Uri.parse(file.getString("uri")),null);val index=(0 until ex.trackCount).first{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")};ex.selectTrack(index);val format=ex.getTrackFormat(index);val decoder=MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!);decoder.configure(format,null,null,0);decoder.start();var inputEnd=false;var outputEnd=false;var firstSum=0.0;var lastSum=0.0;var firstN=0L;var lastN=0L;val info=MediaCodec.BufferInfo();val deadline=SystemClock.elapsedRealtime()+15000
  while(!outputEnd&&SystemClock.elapsedRealtime()<deadline){if(!inputEnd){val n=decoder.dequeueInputBuffer(1000);if(n>=0){val b=decoder.getInputBuffer(n)!!;val size=ex.readSampleData(b,0);if(size<0){decoder.queueInputBuffer(n,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true}else{decoder.queueInputBuffer(n,0,size,ex.sampleTime,0);ex.advance()}}}
   val n=decoder.dequeueOutputBuffer(info,1000);if(n>=0){val b=decoder.getOutputBuffer(n)!!.order(ByteOrder.LITTLE_ENDIAN);b.position(info.offset);b.limit(info.offset+info.size);while(b.remaining()>=2){val x=b.short.toDouble();if(info.presentationTimeUs in 400000..1600000){firstSum+=x*x;firstN++};if(info.presentationTimeUs>3000000){lastSum+=x*x;lastN++}};outputEnd=info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0;decoder.releaseOutputBuffer(n,false)}}
  decoder.stop();decoder.release();ex.release();assertTrue(outputEnd);return obj("firstRms" to sqrt(firstSum/max(1,firstN)),"lastRms" to sqrt(lastSum/max(1,lastN)),"firstSamples" to firstN,"lastSamples" to lastN)
 }
 @Test fun spatialAndAudio(){
  remember()
  validation()
  call("upscale","configure",obj("algorithm" to "SGSR","lowResolution" to true,"quality" to "性能"))
  try{
   call("framegen","start",target.put("backend","WFG").put("multiplier",2))
   grantOnce()
   waitFor{FrameGeneration.running&&!FrameGeneration.paused}
   val id=SharedCapture.activeId()
   call("upscale","start",target)
   waitFor{UpscaleSession.mode=="downscalePendingRestart"}
   assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:0.5"))
   shell("am force-stop local.odin.validation")
   SystemClock.sleep(350)
   validation()
   waitFor{UpscaleSession.inputWidth==960&&UpscaleSession.inputHeight==540&&!FrameGeneration.paused && UpscaleSession.outputFps>0}
   call("recorder","configure",obj("systemAudio" to true,"systemAudioVolume" to 100,"mic" to false,"resolution" to "1080p"))
   call("recorder","start")
   waitFor{RecorderSession.recording()}
   // A short, quiet, capture-eligible signal. Never unmute or change system volume.
   val tone=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
    .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
    .setBufferSizeInBytes(9600).setTransferMode(AudioTrack.MODE_STREAM).build()
   try{
    SystemClock.sleep(400)
    tone.play()
    val samples=ShortArray(14400){(sin(it*2*PI*440/48000)*640).toInt().toShort()}
    tone.write(samples,0,samples.size)
    SystemClock.sleep(150)
   }finally{tone.stop();tone.release()}
   waitFor{RecorderSession.recording()&&capture().optString("recordingTap")=="超分 + 补帧"}
   onlyDisplay(id)
   assertTrue("Playback audio capture",RecorderSession.actualSystem)
   val samples=JSONArray()
   for((algo,backend) in listOf("SGSR" to "WFG","FSR" to "LSFG")){
    call("upscale","configure",obj("algorithm" to algo))
    call("framegen","configure",obj("backend" to backend,"multiplier" to 2))
    SystemClock.sleep(1300)
    shell("cmd game set --fps 30 local.odin.validation");SystemClock.sleep(1200)
    val first=capture()
    val time=SystemClock.elapsedRealtime()
    repeat(5){SystemClock.sleep(1000)
     samples.put(main{obj("name" to "$algo-$backend","elapsed" to SystemClock.elapsedRealtime(),
      "frame" to value("framegen"),"scale" to value("upscale"),"capture" to capture(),"frames" to value("frames"))})
    }
    val elapsed=SystemClock.elapsedRealtime()-time
    val out=(capture().getLong("generatedOutputFrames")-first.getLong("generatedOutputFrames"))*1000.0/elapsed
    log("rates",samples)
    note("$algo-$backend".lowercase())
    assertTrue("output frames $out",out>0)
    assertEquals(960,capture().getInt("width"))
    assertEquals("超分 + 补帧",capture().getString("recordingTap"))
   }
   call("recorder","stop")
   waitFor{RecorderService.instance==null}
   val result=checkNotNull(RecorderSession.lastFile)
   assertTrue(result.getBoolean("hasAudio"))
   val audio=rms(result)
   log("decoded-audio",audio)
   verifyVideo("spatial-mp4",1920,1080)
   assertTrue("Playback signal $audio",audio.getDouble("firstRms")>0.5)
   onlyDisplay(id)
   call("upscale","stop");waitFor{UpscaleService.instance==null}
   assertEquals(1920,capture().getInt("width"))
   onlyDisplay(id)
   assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"))
  }finally{
   call("upscale","stop");call("framegen","stop")
   waitFor{UpscaleService.instance==null&&FrameGeneration.instance==null}
   call("upscale","configure",obj("lowResolution" to false))
   shell("am force-stop local.odin.validation")
   shell("cmd game set --fps 60 local.odin.validation")
  }
 }

 @Test fun cadence(){
  remember()
  validation()
  try{
   call("upscale","start",target)
   grantOnce()
   waitFor{UpscaleSession.phase=="running"}
   shell("cmd game set --fps 120 local.odin.validation")
   call("framegen","start",target.put("backend","LSFG").put("multiplier",2))
   waitFor{FrameGeneration.running}
   call("recorder","start")
   waitFor{RecorderSession.recording()}
   val samples=JSONArray()
   for(engine in listOf("LSFG","WFG")){
    call("framegen","configure",obj("backend" to engine))
    SystemClock.sleep(2300)
    repeat(5){
     SystemClock.sleep(1000)
     samples.put(main{obj("name" to engine,"elapsed" to SystemClock.elapsedRealtime(),"frame" to value("framegen"),
      "capture" to capture(),"frames" to value("frames"))})
    }
    log("cadence",samples)
   }
   call("recorder","stop");verifyVideo("cadence-mp4")
  }finally{shell("cmd game set --fps 60 local.odin.validation")}
 }
 @Test fun pluginCancellation(){
  remember()
  call("framegen","start",target)
  grantOnce()
  waitFor{FrameGeneration.running}
  val id=SharedCapture.activeId()
  call("recorder","start",caller="community.lightgrid")
  val end=SystemClock.uptimeMillis()+6000
  var cancelled=false
  while(!cancelled&&SystemClock.uptimeMillis()<end){
   val root=auto.rootInActiveWindow
   if(root?.packageName?.toString()==ctx.packageName && root.findAccessibilityNodeInfosByText("允许插件录制屏幕").isNotEmpty()){
    shot("plugin-confirm")
    cancelled=root.findAccessibilityNodeInfosByText("取消").any{it.isClickable&&it.performAction(AccessibilityNodeInfo.ACTION_CLICK)}
   }
   SystemClock.sleep(90)
  }
  assertTrue(cancelled)
  waitFor{RecorderSession.state=="idle"}
  assertTrue(FrameGeneration.running);onlyDisplay(id)
  note("plugin-declined")
 }
}
