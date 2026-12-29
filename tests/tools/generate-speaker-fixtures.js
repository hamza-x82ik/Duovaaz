// Generates protocol/fixtures/speaker.json (protocol/v2.md) independently of both implementations.
const fs=require("fs");
const frame=(t,p)=>{const b=Buffer.alloc(5+p.length);b.writeUInt32BE(p.length+1,0);b[4]=t;p.copy(b,5);return b};
const j=o=>Buffer.from(JSON.stringify(o),"utf8");
const sound=(stream,seq,idx,f)=>{const b=Buffer.alloc(16+4*480);b.writeUInt32BE(stream,0);b.writeUInt32BE(seq,4);b.writeBigUInt64BE(BigInt(idx),8);for(let i=0;i<960;i++)b.writeInt16LE(f(i),16+2*i);return b};
const ramp=i=>((i*131)%65536)-32768;
const session="0123456789abcdef0123456789abcdef";
const fx=[];const add=(name,type,payload,extra)=>{fx.push({name,type,hex:frame(type,payload).toString("hex"),...extra})};
add("hello",1,j({version:2,mode:"speaker",deviceId:"00000000-0000-4000-8000-000000000001",deviceName:"Téléphone",auth:{kind:"credential",value:"AAAA"}}));
add("hello_resume",1,j({version:2,mode:"speaker",deviceId:"00000000-0000-4000-8000-000000000001",deviceName:"Téléphone",auth:{kind:"credential",value:"AAAA"},resume:session}));
add("ready",2,j({version:2,mode:"speaker",receiverName:"Laptop"}));
add("ask",8,j({session}));add("accept",9,j({session}));
add("start",10,j({session,stream:1,codec:"pcm16",sampleRate:48000,channels:2,frameMs:10}));
add("sound",11,sound(1,1,480,ramp),{stream:1,sequence:1,sampleIndex:480});
add("sound_sequence_last",11,sound(4294967295,4294967295,"2061584301600",()=>0),{stream:4294967295,sequence:4294967295,sampleIndex:2061584301600});
add("report",12,j({session,state:"playing",muted:false,output:"speaker",volume:65,bufferMs:48,outputMs:40,firstSoundMs:95,lost:0,underflows:0,droppedMs:0,ppm:12}));
add("mark",13,j({session,mark:3}));add("hold",14,j({session,reason:"source_missing"}));add("end",15,j({session,reason:"stopped"}));
fs.writeFileSync(process.argv[2],JSON.stringify({note:"Samples in \"sound\" are ((i*131) mod 65536) - 32768, left and right in turn.",frames:fx},null,1)+"\n");
