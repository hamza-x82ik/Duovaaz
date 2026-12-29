package io.github.hamzax82ik.pocketmic.core
import java.nio.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicLong
import org.junit.Test
class ExtendedTimeoutProbe {
 @Test fun sharedUnknown()=trial(true,false)
 @Test fun exclusiveUnknown()=trial(false,false)
 @Test fun sharedKnown()=trial(true,true)
 private fun trial(shared:Boolean,timestamps:Boolean){
  val id=TestIdentity()
  FakeReceiver(id.context){FakeReceiver.ready(it)}.use {rx->
   val muted=CountDownLatch(1)
   val s=MicSession(SessionConfig(id.fingerprint,"id","test",AuthInfo("credential","dummy"),48000,startMuted=true),TcpConnector(listOf("127.0.0.1"),rx.port),{
    if(it is SessionState.Muted)muted.countDown()
   })
   val phone=PretendAndroid(48000).apply{delayNs=320_000_000L;tellsTime=timestamps}
   val opening=AtomicLong(Long.MAX_VALUE)
   val ready=CountDownLatch(1);val warnings=AtomicLong()
   val recorder=object:Recorder{
    var starts=0
    var offset=0L
    val reader=BufferReader(phone.source){phone.now}
    override fun start(){
     if(starts++==0)offset=System.nanoTime()-phone.now
     else phone.restart(hardwareGoesOn=shared)
     reader.started()
    }
    override fun read(buffer:ShortArray):Int{
     phone.times.clear()
     val n=reader.read(buffer)
     val wait=phone.now+offset-System.nanoTime()
     if(wait>0)TimeUnit.NANOSECONDS.sleep(wait)
     for(i in 0 until n)buffer[i]=if(phone.times[i]+offset<opening.get())12345 else 4000
     ready.countDown()
     return n
    }
    override fun recordedSince()=reader.recordedSince+offset
    override fun stop(){}
    override fun release(){}
   }
   val capture=CaptureLoop(recorder,48000,{null})
   s.start()
   try{
    check(muted.await(4,TimeUnit.SECONDS))
    capture.start(onFrame={s.offer(it)},onFailed={},onUnproven={warnings.incrementAndGet()})
    check(ready.await(3,TimeUnit.SECONDS))
    Thread.sleep(100)
    check(rx.frames.none{it.type==MessageType.AUDIO})
    opening.set(System.nanoTime());s.setMuted(false)
    Thread.sleep(2300)
    val values=rx.frames.filter{it.type==MessageType.AUDIO}.flatMap{
     val buf=ByteBuffer.wrap(it.payload).order(ByteOrder.LITTLE_ENDIAN);buf.position(12)
     List(buf.remaining()/2){buf.short.toInt()}
    }
    println("shared=$shared timestamps=$timestamps starts="+recorder.starts+" marked="+values.count{it==12345}+" fresh="+values.count{it==4000})
    check(!values.contains(12345));println("warnings="+warnings.get());if(timestamps){check(values.contains(4000));check(warnings.get()==0L)}else{check(values.isEmpty());check(warnings.get()==1L)}
   }finally{capture.stop();s.stop();check(capture.awaitReleased(2000))}
  }
 }
}


