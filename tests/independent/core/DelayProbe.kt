package io.github.hamzax82ik.pocketmic.core
import java.nio.*
import java.util.concurrent.*
import org.junit.Test
class DelayProbe {
 @Test fun known()=probe(true)
 @Test fun missing()=probe(false)
 private fun probe(known:Boolean){
  val id=TestIdentity()
  FakeReceiver(id.context){FakeReceiver.ready(it)}.use {rx->
   val live=CountDownLatch(1); val muted=CountDownLatch(1)
   val s=MicSession(SessionConfig(id.fingerprint,"id","test",AuthInfo("credential","dummy"),48000,startMuted=true),TcpConnector(listOf("127.0.0.1"),rx.port),{
    if(it is SessionState.Muted)muted.countDown()
    if(it is SessionState.Live)live.countDown()
   })
   s.start()
   try{
    check(muted.await(4,TimeUnit.SECONDS))
    var stamp:Long?=null
    val data=ShortArray(480)
    val reader=BufferReader(object:SoundBuffer{
     override fun take(into:ShortArray,offset:Int,count:Int,wait:Boolean):Int{
      if(!wait)return 0
      data.copyInto(into);return count
     }
     override fun recordedAt(sample:Long)=stamp
    })
    val b=ShortArray(480)
    if(!known){stamp=System.nanoTime()-5000000;reader.read(b)}
    val actual=System.nanoTime()
    data.fill(12345)
    stamp=if(known)actual else null
    Thread.sleep(30)
    val opening=System.nanoTime()
    s.setMuted(false);check(live.await(3,TimeUnit.SECONDS))
    Thread.sleep(if(known)280 else 20)
    reader.read(b)
    val accepted=s.offer(b,reader.recordedSince)
    Thread.sleep(30)
    check(s.offer(ShortArray(480){4000}))
    Thread.sleep(300)
    val values=rx.frames.filter{it.type==MessageType.AUDIO}.flatMap{
     val buf=ByteBuffer.wrap(it.payload).order(ByteOrder.LITTLE_ENDIAN);buf.position(12)
     List(buf.remaining()/2){buf.short.toInt()}
    }
    println("known=$known trueMs="+(actual-opening)/1e6+" inferredMs="+(reader.recordedSince-opening)/1e6+" accepted=$accepted marked="+values.count{it==12345}+" fresh="+values.count{it==4000})
    check(values.contains(4000)); check(!values.contains(12345))
   }finally{s.stop()}
  }
 }
}
