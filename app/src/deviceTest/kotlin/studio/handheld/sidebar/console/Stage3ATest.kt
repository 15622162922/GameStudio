package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.graphics.Bitmap
import android.media.*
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
import java.nio.ByteOrder
import java.util.concurrent.*
import kotlin.math.*

class Stage3ATest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime
 private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T{var result:T?=null;var failure:Throwable?=null;inst.runOnMainSync{try{result=block()}catch(t:Throwable){failure=t}};failure?.let{throw it};@Suppress("UNCHECKED_CAST")return result as T}
 private fun shell(command:String)=FileInputStream(auto.executeShellCommand(command).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun waitFor(ms:Long=15000,test:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(test))return;SystemClock.sleep(70)};assertTrue("Timeout ${RecorderSession.snapshot()}",main(test))}
 private fun call(cap:String="recorder",op:String,args:JSONObject=JSONObject(),caller:String="official.core"):Any?{val latch=CountDownLatch(1);var value:Any?=null;var error:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/$cap","operation" to op,"arguments" to args)){v,e->value=v;error=e;latch.countDown()}};assertTrue(latch.await(25,TimeUnit.SECONDS));error?.let{throw it};return value}
 private fun log(name:String,v:Any){File(ctx.getExternalFilesDir(null),"s3a-$name.json").writeText(v.toString())}
 private fun shot(name:String){auto.takeScreenshot().also{b->File(ctx.getExternalFilesDir(null),"s3a-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Before fun setup(){auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val services=shell("settings get secure enabled_accessibility_services");try{shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"));SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $services")}}
  waitFor{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap();ctx.assets.open("plugins/community.lightgrid.hplugin").use{r.installZip(it,"asset:community.lightgrid.hplugin")};r.setEnabled("community.lightgrid",true);r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
  call(op="stop");waitFor{RecorderService.instance==null};shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(400)
 }
 @After fun cleanup(){runCatching{call(op="stop")};waitFor{RecorderService.instance==null};main{r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}};shell("am start -n studio.handheld.sidebar/.MainActivity")}
 private fun consent(denyAudio:Boolean=false){val end=SystemClock.uptimeMillis()+25000;while(SystemClock.uptimeMillis()<end){if(RecorderSession.recording())return;val root=auto.rootInActiveWindow
  val labels=if(root?.packageName?.toString()?.contains("permissioncontroller")==true)if(denyAudio)listOf("不允许","拒绝","Don't allow")else listOf("使用应用时","仅在使用该应用时允许","允许","While using the app")else listOf("开始","立即开始","Start now")
  for(label in labels)root?.findAccessibilityNodeInfosByText(label)?.forEach{if(it.text?.toString()==label&&it.isClickable)it.performAction(AccessibilityNodeInfo.ACTION_CLICK)}
  if(RecorderSession.state=="error")fail(RecorderSession.snapshot().toString());SystemClock.sleep(150)
 };fail("Consent: ${RecorderSession.snapshot()}")}
 private fun finishFile():JSONObject{call(op="stop");waitFor{RecorderService.instance==null};assertEquals(RecorderSession.error,"idle",RecorderSession.state);val f=RecorderSession.lastFile;assertNotNull(f);return f!!}
 private fun metadata(file:JSONObject):JSONObject{
  val uri=Uri.parse(file.getString("uri"));val m=MediaMetadataRetriever();m.setDataSource(ctx,uri);val duration=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong();val width=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt();val height=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt();m.release()
  val ex=MediaExtractor();ex.setDataSource(ctx,uri,null);val tracks=JSONArray();var fps=0.0
  for(i in 0 until ex.trackCount){val format=ex.getTrackFormat(i);val mime=format.getString(MediaFormat.KEY_MIME)!!;val info=obj("mime" to mime,"format" to format.toString());if(mime.startsWith("video/")){ex.selectTrack(i);var first=-1L;var last=0L;var count=0;while(ex.sampleTime>=0){if(first<0)first=ex.sampleTime;last=ex.sampleTime;count++;ex.advance()};ex.unselectTrack(i);fps=if(last>first)(count-1)*1e6/(last-first)else 0.0;info.put("samples",count).put("measuredFps",fps)};tracks.put(info)};ex.release()
  return obj("file" to file,"durationMs" to duration,"width" to width,"height" to height,"tracks" to tracks,"measuredFps" to fps)
 }
 private fun tone():Pair<()->Unit,AudioTrack>{var active=true;val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build()).setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(9600).setTransferMode(AudioTrack.MODE_STREAM).build();track.play();val t=Thread{var index=0L;val samples=ShortArray(480);while(active){for(n in samples.indices)samples[n]=(sin((index++)*2*PI*880/48000)*18000).toInt().toShort();track.write(samples,0,samples.size)}};t.start();return Pair({active=false;t.join(1000);track.stop();track.release()},track)}
 private fun rms(file:JSONObject):JSONObject{
  val ex=MediaExtractor();ex.setDataSource(ctx,Uri.parse(file.getString("uri")),null);val index=(0 until ex.trackCount).first{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")};ex.selectTrack(index);val format=ex.getTrackFormat(index);val decoder=MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!);decoder.configure(format,null,null,0);decoder.start();var inputEnd=false;var outputEnd=false;var firstSum=0.0;var lastSum=0.0;var firstN=0L;var lastN=0L;val info=MediaCodec.BufferInfo();val deadline=SystemClock.elapsedRealtime()+15000
  while(!outputEnd&&SystemClock.elapsedRealtime()<deadline){if(!inputEnd){val n=decoder.dequeueInputBuffer(1000);if(n>=0){val b=decoder.getInputBuffer(n)!!;val size=ex.readSampleData(b,0);if(size<0){decoder.queueInputBuffer(n,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true}else{decoder.queueInputBuffer(n,0,size,ex.sampleTime,0);ex.advance()}}}
   val n=decoder.dequeueOutputBuffer(info,1000);if(n>=0){val b=decoder.getOutputBuffer(n)!!.order(ByteOrder.LITTLE_ENDIAN);b.position(info.offset);b.limit(info.offset+info.size);while(b.remaining()>=2){val x=b.short.toDouble();if(info.presentationTimeUs in 400000..1600000){firstSum+=x*x;firstN++};if(info.presentationTimeUs>3000000){lastSum+=x*x;lastN++}};outputEnd=info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0;decoder.releaseOutputBuffer(n,false)}}
  decoder.stop();decoder.release();ex.release();assertTrue(outputEnd);return obj("firstRms" to sqrt(firstSum/max(1,firstN)),"lastRms" to sqrt(lastSum/max(1,lastN)),"firstSamples" to firstN,"lastSamples" to lastN)
 }
 @Test fun videoAudioSmoke(){
  shell("pm grant studio.handheld.sidebar android.permission.RECORD_AUDIO")
  call(op="configure",args=obj("resolution" to "720p","fps" to 30,"codec" to "H.264","bitrateMbps" to 8,"systemAudio" to true,"systemAudioVolume" to 100,"mic" to true,"micGain" to 0,"floatingTimer" to true))
  call(op="start",caller="community.lightgrid");consent();val tone=tone()
  try{SystemClock.sleep(2100);log("audio-running",main{RecorderSession.snapshot()});shot("recording");assertTrue(RecorderSession.actualSystem);assertTrue(RecorderSession.actualMic);call(op="configure",args=obj("systemAudioVolume" to 0));SystemClock.sleep(2300)}finally{tone.first()}
  val file=finishFile();val meta=metadata(file);meta.put("audioRms",rms(file));log("audio-file",meta);assertEquals(1280,meta.getInt("width"));assertEquals(720,meta.getInt("height"));assertTrue(meta.getLong("durationMs")>=3500);assertTrue(meta.getJSONObject("audioRms").getDouble("firstRms")>50);assertTrue(meta.getJSONObject("audioRms").getDouble("lastRms")<meta.getJSONObject("audioRms").getDouble("firstRms")*.1)
  ctx.contentResolver.openInputStream(Uri.parse(file.getString("uri")))!!.use{input->File(ctx.getExternalFilesDir(null),"s3a-review.mp4").outputStream().use{input.copyTo(it)}}
 }
 @Test fun videoMatrix(){
  val results=JSONArray();shell("am start -W -n local.odin.validation/.MainActivity --ei fps 120")
  for((resolution,fps,codec) in listOf(Triple("720p",30,"H.264"),Triple("1080p",60,"H.264"),Triple("原生",120,"H.265"))){call(op="configure",args=obj("resolution" to resolution,"fps" to fps,"codec" to codec,"bitrateMbps" to 16,"systemAudio" to false,"mic" to false));call(op="start");consent();SystemClock.sleep(3800);val state=main{RecorderSession.snapshot()};val file=finishFile();val meta=metadata(file).put("state",state);results.put(meta);assertTrue(meta.getDouble("measuredFps")>20);assertEquals(if(codec=="H.265")"video/hevc"else"video/avc",meta.getJSONArray("tracks").getJSONObject(0).getString("mime"));call(op="deleteFile",args=obj("uri" to file.getString("uri")))};log("video-matrix",results)
 }
 @Test fun deniedAudioFallback(){
  Assume.assumeTrue(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
  call(op="configure",args=obj("resolution" to "720p","fps" to 30,"codec" to "H.264","systemAudio" to true,"mic" to true));call(op="start");consent(true);SystemClock.sleep(3300);assertFalse(RecorderSession.actualSystem);assertFalse(RecorderSession.actualMic);assertTrue(RecorderSession.status.contains("仅录画面"));val state=RecorderSession.snapshot();val file=finishFile();val meta=metadata(file).put("state",state);assertEquals(1,meta.getJSONArray("tracks").length());log("denied-fallback",meta);call(op="deleteFile",args=obj("uri" to file.getString("uri")))
 }
 private fun source(){shell("am start -W -n local.odin.validation/.MainActivity --ei fps 120");SystemClock.sleep(400)}
 private fun grantOther(ready:()->Boolean){val end=SystemClock.elapsedRealtime()+20000;while(!main(ready)&&SystemClock.elapsedRealtime()<end){auto.rootInActiveWindow?.findAccessibilityNodeInfosByText("开始")?.forEach{if(it.text?.toString()=="开始"&&it.isClickable)it.performAction(AccessibilityNodeInfo.ACTION_CLICK)};SystemClock.sleep(150)};assertTrue(main(ready))}
 @Test fun sharedAndLifecycle(){
  call(op="configure",args=obj("systemAudio" to false,"mic" to false,"resolution" to "720p","fps" to 30,"codec" to "H.264"));source()
  call("framegen","start",obj("sourcePackage" to "local.odin.validation","backend" to "WFG","multiplier" to 2));grantOther{FrameGeneration.running}
  val id=SharedCapture.activeId()
  call(op="start");waitFor{RecorderSession.recording()};assertNotNull(FrameGeneration.instance);SystemClock.sleep(2600)
  call("upscale","start",obj("sourcePackage" to "local.odin.validation"));waitFor{UpscaleSession.phase=="running"}
  assertEquals(id,SharedCapture.activeId());assertTrue(RecorderSession.recording())
  val file=finishFile();log("record-and-upscale",metadata(file));call(op="deleteFile",args=obj("uri" to file.getString("uri")))
  call(op="start");waitFor{RecorderSession.recording()};assertNotNull(UpscaleService.instance);SystemClock.sleep(2600)
  shell("input keyevent 223");waitFor{RecorderService.instance==null&&UpscaleService.instance==null&&FrameGeneration.instance==null};val sleepFile=RecorderSession.lastFile!!;log("sleep-finalized",metadata(sleepFile));assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));assertFalse(shell("dumpsys window").contains("Odin Recorder Timer"));shell("input keyevent 224");shell("input keyevent 96");call(op="deleteFile",args=obj("uri" to sleepFile.getString("uri")))
  source();call(op="start");consent();SystemClock.sleep(2200)
  main{val field=RecorderService::class.java.getDeclaredField("minimumFreeBytes").apply{isAccessible=true};field.setLong(RecorderService.instance,Long.MAX_VALUE)}
  waitFor{RecorderService.instance==null};val lowFile=RecorderSession.lastFile!!;log("low-storage-finalized",metadata(lowFile));call(op="deleteFile",args=obj("uri" to lowFile.getString("uri")))
  call(op="start");consent();SystemClock.sleep(2200)
  main{val field=RecorderService::class.java.getDeclaredField("projection").apply{isAccessible=true};(field.get(RecorderService.instance) as android.media.projection.MediaProjection).stop()}
  waitFor{RecorderService.instance==null};val revokeFile=RecorderSession.lastFile!!;log("projection-stop-finalized",metadata(revokeFile));call(op="deleteFile",args=obj("uri" to revokeFile.getString("uri")))
 }
 private fun chord(first:Int=317){
  assertTrue(shell("getevent -pl /dev/input/event7").contains("Xbox Wireless Controller"))
  try{for(k in listOf(first,318)){shell("sendevent /dev/input/event7 1 $k 1");shell("sendevent /dev/input/event7 0 0 0");SystemClock.sleep(70)}}finally{for(k in listOf(318,first)){shell("sendevent /dev/input/event7 1 $k 0");shell("sendevent /dev/input/event7 0 0 0")}}
 }
 @Test fun realHotkeyAndTimer(){
  call(op="configure",args=obj("hotkey" to "L3 + R3","systemAudio" to false,"mic" to false,"floatingTimer" to true,"fps" to 30,"resolution" to "720p","codec" to "H.264"));source();chord();waitFor{RecorderSession.state=="awaiting_consent"};consent();SystemClock.sleep(1300);assertTrue(shell("dumpsys window").contains("Odin Recorder Timer"));shot("hotkey-timer")
  call(op="configure",args=obj("floatingTimer" to false));SystemClock.sleep(700);assertFalse(shell("dumpsys window").contains("Odin Recorder Timer"));call(op="configure",args=obj("floatingTimer" to true));SystemClock.sleep(700);chord();waitFor{RecorderService.instance==null};val file=RecorderSession.lastFile!!;log("hotkey-file",metadata(file));call(op="deleteFile",args=obj("uri" to file.getString("uri")))
  call(op="configure",args=obj("hotkey" to "SELECT + R3"));chord(314);waitFor{RecorderSession.state=="awaiting_consent"};SystemClock.sleep(700);shell("input keyevent 4");waitFor{RecorderSession.state=="idle"}
  call(op="configure",args=obj("hotkey" to "关闭"));chord();SystemClock.sleep(500);assertEquals("idle",RecorderSession.state);call(op="configure",args=obj("hotkey" to "L3 + R3"))
 }
 @Test fun webAndConsoleVisual(){
  main{r.bindSlot("community.lightgrid/sidebar");SidebarService.instance!!.toggleConsole()};lateinit var surface:WebPluginSurface
  waitFor{val host=SidebarService::class.java.getDeclaredField("consoleHost").apply{isAccessible=true}.get(SidebarService.instance) as ConsoleOverlayHost;val web=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}.get(host) as? WebPluginSurface;if(web?.ready==true){surface=web;true}else false}
  fun js(code:String):String{val latch=CountDownLatch(1);var out="";main{surface.web.evaluateJavascript(code){out=it;latch.countDown()}};assertTrue(latch.await(5,TimeUnit.SECONDS));return out}
  SystemClock.sleep(1600);shell("screencap -p /sdcard/Android/data/studio.handheld.sidebar/files/s3a-lightgrid.png");log("lightgrid-bounds",js("JSON.stringify({footer:document.querySelector('footer').getBoundingClientRect().bottom,shell:document.querySelector('.shell').getBoundingClientRect().bottom,height:innerHeight,record:document.getElementById('recordToggle').getBoundingClientRect().bottom})"))
  call(op="configure",args=obj("systemAudio" to false,"mic" to false));js("document.getElementById('recordToggle').click()");consent();SystemClock.sleep(2500);shot("web-recording");val file=finishFile();call(op="deleteFile",args=obj("uri" to file.getString("uri")));main{r.restoreSidebar()}
  shell("am start -n studio.handheld.sidebar/.MainActivity");main{val s=UiStore.get(ctx);s.openPage("extensions");s.extensionTab=1};SystemClock.sleep(800);shot("record-workspace")
  // The explicit column assertion lives in Stage3AUiTest; do not use guessed coordinates here.
  main{val s=UiStore.get(ctx);s.invoke("recorder","listFiles");s.dialog="library"};SystemClock.sleep(700);shot("library");shell("input keyevent 97");SystemClock.sleep(300)
  main{SidebarService.instance!!.toggleConsole()};SystemClock.sleep(500);shot("sidebar-common");repeat(3){shell("input keyevent 103");SystemClock.sleep(150)};shot("sidebar-enhancement");shell("input keyevent 97");shell("input keyevent 103");SystemClock.sleep(350);shot("return-shoulder")
 }
 @Test fun serviceExitAndLibrary(){
  call(op="configure",args=obj("systemAudio" to false,"mic" to false,"resolution" to "720p","fps" to 30,"codec" to "H.264"));source();call(op="start");consent();SystemClock.sleep(2600)
  val services=shell("settings get secure enabled_accessibility_services")
  try{
   shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"))
   waitFor{SidebarService.instance==null&&RecorderService.instance==null}
   assertFalse(shell("dumpsys window").contains("Odin Recorder Timer"));assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"))
   log("service-exit-file",metadata(RecorderSession.lastFile!!))
  }finally{shell("settings put secure enabled_accessibility_services $services");waitFor{SidebarService.instance!=null}}
  val file=RecorderSession.lastFile!!;call(op="listFiles");assertTrue((0 until RecorderSession.files.length()).any{RecorderSession.files.getJSONObject(it).getString("uri")==file.getString("uri")})
  shell("am start -W -n studio.handheld.sidebar/.MainActivity");call(op="openFile",args=obj("uri" to file.getString("uri")));SystemClock.sleep(1000)
  var root=auto.rootInActiveWindow;log("player-handoff",obj("windowPackage" to root?.packageName,"activities" to shell("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")))
  assertNotEquals("Player did not receive the URI",ctx.packageName,root?.packageName?.toString())
  // A system resolver is a valid handoff; select a video-capable handler if offered.
  for(label in listOf("仅此一次","仅一次","Just once"))root?.findAccessibilityNodeInfosByText(label)?.firstOrNull{it.isClickable}?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
  SystemClock.sleep(500);shot("player");shell("input keyevent 4");shell("am start -W -n studio.handheld.sidebar/.MainActivity")
  val before=RecorderSession.files.length();call(op="deleteFile",args=obj("uri" to file.getString("uri")));assertEquals(before-1,RecorderSession.files.length())
  assertNull(ctx.contentResolver.query(Uri.parse(file.getString("uri")),arrayOf("_id"),null,null,null)?.use{if(it.moveToFirst())it.getLong(0)else null})
  log("library-deleted",obj("uri" to file.getString("uri"),"remaining" to RecorderSession.files))
 }
}
