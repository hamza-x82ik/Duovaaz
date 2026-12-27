package io.github.hamzax82ik.pocketmic.core
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import org.junit.Test
import org.junit.After
class IndependentReverseTest {
 private val id=TestIdentity()
 private val pc=FakeLaptop(id.context)
 private val offset=AtomicLong()
 private val devices=CopyOnWriteArrayList<PretendSpeaker>()
 private val hw=object:SpeakerHardware {
  override fun open()=PretendSpeaker(4).also{devices+=it}
  override val output="headphones"
  override val gain=1f
  override val volume=1f
 }
 private val phone=SpeakerClient(SpeakerConfig(id.fingerprint,"a","test","test"),TcpConnector(listOf("127.0.0.1"),pc.port),hw,{}){System.nanoTime()+offset.get()}
 private val name="ac".repeat(16)
 private fun waitFor(f:()->Boolean){val deadline=System.nanoTime()+4000000000L;while(!f()){check(System.nanoTime()<deadline);Thread.sleep(1)}}
 @After fun cleanup(){phone.close();pc.close()}
 @Test fun deadline(){
  phone.setStandby(true);waitFor{phone.status.linked}
  pc.ask(name);waitFor{phone.status.phase==SpeakerPhase.INVITED}
  Thread.sleep(20)
  val end=phone.status.endsAt!!
  offset.set(end-System.nanoTime()+50000000)
  val ok=phone.accept(name)
  Thread.sleep(250)
  println("50ms past deadline accepted=$ok wireAccept="+pc.frames.count{it.type==MessageType.ACCEPT}+" phase="+phone.status.phase)
  check(!ok)
 }
 @Test fun pulses(){
  val old=phone.request()!!
  waitFor{pc.reports.isNotEmpty()}
  phone.stop()
  val current=phone.request()!!
  waitFor{pc.reports.lastOrNull()?.session==current}
  pc.start(old);pc.sound(-10000,10);Thread.sleep(150);check(devices.isEmpty())
  pc.start(current)
  val pulses=mutableListOf<Long>()
  val start=System.nanoTime()
  repeat(255){i->
   val left=start+10000000L*i-System.nanoTime()
   if(left>0) java.util.concurrent.TimeUnit.NANOSECONDS.sleep(left)
   val pulse=i>=40&&i<240&&i%10==0
   if(pulse)pulses+=System.nanoTime()
   pc.sound(if(pulse)12000 else 0)
  }
  val out=devices.single()
  val hits=out.heard.filter{it.value>6000}
  val delays=hits.zip(pulses){h,p->(h.at-p)/1000000.0}.sorted()
  println("hits="+hits.size+" delays="+delays+" stats="+phone.numbers.buffer)
  check(hits.size==20)
  check(out.heard.none{it.value < -4000})
  phone.interrupt(Interruption.NO_OUTPUT)
  val cut=System.nanoTime()
  pc.sound(-10000,12);Thread.sleep(160)
  check(out.isClosed && out.heard.none{it.at>cut&&it.value!=0})
  phone.resume(Interruption.NO_OUTPUT);Thread.sleep(80);check(devices.size==1)
  pc.start(current,2);pc.sound(10000,12,2);waitFor{devices.last().heard.any{it.value>5000}}
  phone.stop();val stop=System.nanoTime()
  pc.sound(-10000,12,2);Thread.sleep(200)
  check(devices.last().isClosed&&devices.last().heard.none{it.at>stop&&it.value!=0})
  println("stale, pause, resume, stop passed")
 }
 @Test fun inFlightStart(){
  phone.setStandby(true);waitFor{phone.status.linked}
  pc.ask(name);waitFor{phone.status.phase==SpeakerPhase.INVITED}
  check(phone.accept(name));waitFor{pc.reports.isNotEmpty()}
  val field=FakeLaptop::class.java.getDeclaredField("output").apply{isAccessible=true}
  val socket=field.get(pc) as java.io.OutputStream
  val held=java.io.ByteArrayOutputStream()
  field.set(pc,held)
  pc.start(name)
  phone.setMuted(true);waitFor{pc.reports.last().muted}
  pc.sound(-11500,10)
  phone.setMuted(false);waitFor{!pc.reports.last().muted}
  field.set(pc,socket)
  socket.write(held.toByteArray())
  Thread.sleep(240)
  pc.marks.lastOrNull()?.let{pc.returnMark(it)}
  pc.sound(11500,12)
  Thread.sleep(310)
  val heard=devices.flatMap{it.heard}
  println("START held: marks="+pc.marks.size+" mutedBlocks="+heard.count{it.value < -8000}+" freshBlocks="+heard.count{it.value > 8000})
  check(heard.any{it.value>8000});check(heard.none{it.value < -8000})
 }
}
