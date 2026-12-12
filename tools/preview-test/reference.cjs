const fs=require('fs'),vm=require('vm'),path=require('path');
const web=process.argv[2];
const html=fs.readFileSync(path.join(web,'index.html'),'utf8');
const scripts=[...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m=>m[1]);
const core=scripts.find(s=>s.includes('const SONY_DEFAULT'));
const pipeline=scripts.find(s=>s.includes('function sonyForward'));
const lut=pipeline.slice(pipeline.indexOf('const LUTN ='),pipeline.indexOf('function sonySR2'));
const {api,sonyInvert}=vm.runInThisContext(['(()=>{',core,fs.readFileSync(path.join(web,'a7look.js'),'utf8'),lut,'return {api:A7Look,sonyInvert};})()'].join('\n'));
let p=fs.readFileSync(process.argv[3]);if(p.toString('ascii',0,8)==='A7ICLK02')p=p.subarray(16,16+p.readInt32LE(8));
const ints=(o,n)=>Array.from({length:n},(_,i)=>p.readInt32LE(o+4*i));
const params=o=>({matrix_780f_hex:p.subarray(o,o+276).toString('hex'),cc1_direct_raw:Array.from({length:8},(_,i)=>p.readInt16LE(o+276+2*i)),gamma_7806_y:ints(o+292,128)});
const recipe=api.parse({schema:'a7c2-creative-look/2',target:{model:'ILCE-7CM2',firmware:'2.01'},base:'ST',name:'probe',table_format:'native-5x9x9-s7-planar',table_base64:p.subarray(8,1223).toString('base64'),edit_native:{schema:'a7c2-edit-native-fit/1',gamma_endpoint_policy:'native-point128-at-least-point127',reference_sha256:p.subarray(1235,1267).toString('hex'),gamma_7805_x:ints(1267,128),baseline:params(1779),fitted:params(2583)}});
const base=api.build(recipe,true),fit=api.build(recipe,false),N=33,inv=sonyInvert(base,N),out=[0,0,0],buf=Buffer.alloc(N**3*72);let offset=0;
for(let r=0;r<N;r++)for(let g=0;g<N;g++)for(let b=0;b<N;b++){
 const i=3*(b*N*N+g*N+r),v=inv.slice(i,i+3);for(const x of v){buf.writeDoubleBE(x,offset);offset+=8;}
 api.render(fit,...v,out);for(const x of out){buf.writeDoubleBE(x,offset);offset+=8;}
 api.render(fit,r*32767/32,g*32767/32,b*32767/32,out);for(const x of out){buf.writeDoubleBE(x,offset);offset+=8;}
}
fs.writeFileSync(process.argv[4],buf);
console.log('cutoff',base.cutoff,fit.cutoff,'yg',base.yg.T[1000],base.yg.T[10000],base.yg.T[16000],base.yg.T[16383]);
