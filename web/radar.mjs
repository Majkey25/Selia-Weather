import { setupLightning } from "./lightning.mjs?v=7";
import {adjacentForecast, forecastAnimation} from "./radar-animation.mjs?v=4";
// Data provenance, clock and projection helpers. All timestamps are UTC milliseconds.
export const geoBounds = Object.freeze({south:48.047,west:11.267,north:51.458,east:19.624});
export const radarRoot="https://opendata.chmi.cz/meteorology/weather/radar/composite/pseudocappi2km/png/";
export const radarLegend="https://opendata.chmi.cz/meteorology/weather/radar/scl/scl-dbz-mmh.png";
export const wms="https://geo.weather.gc.ca/geomet";
const layer="GDPS_15km_Precip-Accum1h",style="PRECIPMM-LINEAR",hour=3600000,step=300000;
const merc=lat=>Math.log(Math.tan(Math.PI/4+lat*Math.PI/360));
export function point(p){return [(p.lon-11.267)/9.503*680,(merc(52.167)-merc(p.lat))/(merc(52.167)-merc(48.047))*460-82];}
const iso=t=>new Date(t).toISOString().replace(".000Z","Z");
export function observedURL(t){if(!Number.isFinite(t)||t%step!==0)throw Error("Invalid observed radar time");const v=iso(t);return radarRoot+"pacz2gmaps3.z_cappi020."+v.slice(0,10).replaceAll("-","")+"."+v.slice(11,16).replace(":","")+".0.png";}
export function observedCandidates(now){const end=Math.floor(now/step)*step;return Array.from({length:5},(_,i)=>end-i*step).filter(t=>now-t<=20*60000);}
export function modelTimes(list,run,now){if(!Number.isFinite(run)||run>now||now-run>36*hour)return [];return [...new Set(list.split(",").map(v=>Date.parse(v.trim())).filter(t=>Number.isFinite(t)&&t>now&&t<=now+24*hour&&t>=run))].sort((a,b)=>a-b);}
function qs(obj){return new URLSearchParams(obj).toString()}
export const capabilitiesURL=wms+"?"+qs({service:"WMS",version:"1.3.0",request:"GetCapabilities",layer});
export const wmsLegend=wms+"?"+qs({service:"WMS",version:"1.1.1",request:"GetLegendGraphic",format:"image/png",layer,style});
const {south,west,north,east}=geoBounds,R=6378137;
const mapBox=[R*west*Math.PI/180,R*merc(south),R*east*Math.PI/180,R*merc(north)].join(",");
export function modelImage(t,run){return wms+"?"+qs({service:"WMS",request:"GetMap",version:"1.3.0",layers:layer,styles:style,format:"image/png",transparent:"true",crs:"EPSG:3857",width:"598",height:"378",time:iso(t),dim_reference_time:iso(run),bbox:mapBox,interpolation:"true"});}
function modelTimeline(xml,now){const doc=new DOMParser().parseFromString(xml,"application/xml");if(doc.querySelector("parsererror"))throw Error("XML");const group=[...doc.getElementsByTagNameNS("*","Layer")].find(l=>[...l.children].some(n=>n.localName==="Name"&&n.textContent.trim()===layer));if(!group)throw Error("Layer");const dim=k=>[...group.children].find(n=>n.localName==="Dimension"&&n.getAttribute("name")===k);const run=Date.parse(dim("reference_time")?.getAttribute("default")||""),times=modelTimes(dim("time")?.textContent??"",run,now);if(!times.length)throw Error("No fresh model");return {run,times};}
function picture(url,width,height,cors=false,signal) {
  return new Promise((resolve,reject)=>{
    const im=new Image(), timeout=setTimeout(failed,width===680?7500:22000);
    function cleanup(){
      clearTimeout(timeout);
      signal?.removeEventListener("abort",cancel);
      im.onload=null;
      im.onerror=null;
    }
    function failed(){cleanup();reject(Error("Raster unavailable"))}
    function cancel(){failed();im.removeAttribute("src")}
    signal?.addEventListener("abort",cancel,{once:true});
    im.onload=()=>{
      if(im.naturalWidth!==width || im.naturalHeight!==height) return failed();
      cleanup();
      resolve(im);
    };
    // A provider can allow image display without exposing pixels to canvas.
    // Retry only on an image load error, not a timeout or incorrect dimensions.
    im.onerror=()=>{
      if (signal?.aborted || !im.crossOrigin || cors === "required") return failed();
      im.removeAttribute("crossorigin");
      im.src=url;
    };
    im.alt="";
    im.decoding="async";
    im.referrerPolicy="no-referrer";
    if(cors) im.crossOrigin="anonymous";
    im.src=url;
  });
}
export function setupRadar(initialPlace) {
 const $=id=>document.getElementById(id),panel=$("radar-content"),box=$("radar-image"),status=$("radar-status"),range=$("radar-time"),play=$("radar-play"),scale=$("radar-scale");
 let mode="obs",serial=0,frameSerial=0,times=[],run=0,index=0,playing=false,playTimer=0,lastSuccess=0,onScreen=false,selected=initialPlace,abort=null,pending=false,legendMode="";
 const fmt=new Intl.DateTimeFormat("cs-CZ",{day:"numeric",month:"numeric",hour:"2-digit",minute:"2-digit",timeZone:"Europe/Prague"});
 const str=t=>fmt.format(new Date(t)); const timeOf=t=>new Intl.DateTimeFormat("cs-CZ",{hour:"2-digit",minute:"2-digit",timeZone:"Europe/Prague"}).format(new Date(t));
 const controls=(enable)=>{play.disabled=!enable||times.length<2;range.disabled=!enable||times.length<2;};
 const transition=forecastAnimation();
 let canvasAllowed=true, playbackSource=null, frameRequest=null, drag=null;
 function cancelFrame() {
   ++frameSerial;
   frameRequest?.abort();
   frameRequest=null;
 }
 function stop() {
   playing=false;
   if (playbackSource) {
     cancelFrame();
     playbackSource=null;
   }
   transition.stop();
   clearTimeout(playTimer);
   play.textContent="Přehrát";
   play.setAttribute("aria-pressed","false");
 }
 function pause() {
   const source=playbackSource;
   stop();
   if (source?.image && box.firstElementChild!==source.image) {
     index=source.index;
     range.value=String(index);
     display(source.image,source.time);
   }
 }
 const current=(id)=>id===serial&&onScreen;
 function updatePin(p){selected=p;const pin=$("radar-pin");if(!p){pin.setAttribute("visibility","hidden");pin.removeAttribute("transform");return}const [x,y]=point(p);const ok=Number.isFinite(x)&&x>=0&&x<598&&y>=0&&y<378;pin.setAttribute("visibility",ok?"visible":"hidden");if(ok)pin.setAttribute("transform","translate("+x.toFixed(1)+","+y.toFixed(1)+")");}
 function legend(){if(legendMode===mode)return;legendMode=mode;scale.replaceChildren();const im=new Image();im.alt=mode==="obs"?"Stupnice radarové odrazivosti dBZ a orientační intenzity srážek":"Stupnice modelového hodinového úhrnu v mm";im.loading="lazy";im.referrerPolicy="no-referrer";im.src=mode==="obs"?radarLegend:wmsLegend;scale.append(im);
 const a=document.createElement("a");a.href=mode==="obs"?"https://opendata.chmi.cz/meteorology/weather/radar/":"https://eccc-msc.github.io/open-data/msc-data/nwp_gdps/readme_gdps-geomet_en/";a.textContent=mode==="obs"?"ČHMÚ • radarová měření (CC BY 4.0)":"Environment and Climate Change Canada • MSC GeoMet";const p=$("radar-source");p.replaceChildren(a);if(mode==="model"){p.append(" · ");const lic=document.createElement("a");lic.href="https://eccc-msc.github.io/open-data/licence/readme_en/";lic.textContent="Data Server End-use Licence";p.append(lic)}}
 function display(im,t){im.className=mode==="obs"?"observed-raster":"forecast-raster";box.replaceChildren(im);lastSuccess=t;status.textContent=mode==="obs"?"Měření • "+str(t):"Předpověď • "+timeOf(t-hour)+"–"+str(t);range.setAttribute("aria-valuetext",str(t));$("radar-info").textContent=mode==="obs"?"Odrazivost ve výšce 2 km. Nejde o měření u země ani o předpověď.":"Hodinový úhrn v mm. Model GDPS, výpočet "+str(run)+". Nejedná se o pozorovaný déšť.";updatePin(selected);}
 function clearBusy(){pending=false;controls(times.length>0)}
 function finishDrag(commit=true) {
   if (!drag) return;
   const {timer,queued}=drag;
   drag=null;
   clearTimeout(timer);
   if (commit && queued) loadFrame(index);
 }
 function show(i) {
   if (!onScreen || !times.length) return false;
   cancelFrame();
   if (!playing) play.disabled=true;
   // Keep the displayed frame or error in place until the next forecast is ready.
   playbackSource=playing && mode==="model"
     ? {image:box.firstElementChild,time:lastSuccess,index} : null;
   if (!playbackSource) {
     const t=times[i];
     index=i;
     range.value=String(i);
     range.setAttribute("aria-valuetext",str(t));
     box.replaceChildren();
     lastSuccess=0;
     $("radar-info").textContent="";
     status.textContent="Načítám snímek "+str(t)+"…";
   }
   // Only real inputs start a sampling window. A queued load must not delay the next preview.
   const pointer=drag;
   if (pointer && !playing) {
     if (pointer.timer) {
       // Let the first replacement through halfway into a slow load. Keep the
       // original deadline and allow another early request only after success.
       const preview=performance.now()>=pointer.previewAt;
       pointer.previewAt=Infinity;
       if (preview) return loadFrame(i);
       pointer.queued=true;
       return false;
     }
     const sampleMs=200;
     if (pointer.previewAt!==Infinity) pointer.previewAt=performance.now()+sampleMs/2;
     pointer.timer=setTimeout(()=>{
       pointer.timer=0;
       if (drag===pointer && pointer.queued) {
         pointer.queued=false;
         loadFrame(index);
       }
     },sampleMs);
   }
   return loadFrame(i);
 }
 async function loadFrame(i) {
   const pointer=drag;
   const id=serial, f=frameSerial, t=times[i];
   const previous=playbackSource?.image, start=playbackSource?.time;
   frameRequest=new AbortController();
   const reduced=typeof matchMedia!=="function" || matchMedia("(prefers-reduced-motion: reduce)").matches;
   const useMotion=mode==="model" && canvasAllowed && !reduced && typeof Worker!=="undefined" && typeof WebAssembly!=="undefined";
   const animate=playing && useMotion && previous?.crossOrigin==="anonymous" &&
     adjacentForecast(mode,start,t,reduced);
   try {
     const url=mode==="obs" ? observedURL(t) : modelImage(t,run);
     const im=await picture(url,mode==="obs"?680:598,mode==="obs"?460:378,useMotion,frameRequest.signal);
     if (!current(id) || f!==frameSerial) return false;
     if (pointer && drag===pointer) {
       clearTimeout(pointer.timer);
       pointer.timer=0;
       pointer.previewAt=null;
     }
     if (useMotion && im.crossOrigin!=="anonymous") canvasAllowed=false;
     const ready=performance.now();
     if (animate && playing && im.crossOrigin==="anonymous") {
       await transition.between(previous,im,canvas=>{
         if (box.firstElementChild===canvas) return;
         box.replaceChildren(canvas);
         status.textContent="Odhad pohybu • "+timeOf(start)+"–"+timeOf(t);
         $("radar-info").textContent="Mezisnímek předpovědi GDPS znázorňuje pohyb, neurčuje množství deště.";
       });
       if (!current(id) || f!==frameSerial) return false;
     }
     playbackSource=null;
     index=i;
     range.value=String(i);
     display(im,t);
     if (playing) playTimer=setTimeout(advance,Math.max(0,900-(performance.now()-ready)));
     return true;
   } catch {
     if (current(id) && f===frameSerial) {
       stop();
       index=i;
       range.value=String(i);
       range.setAttribute("aria-valuetext",str(t));
       box.replaceChildren();
       lastSuccess=0;
       $("radar-info").textContent="";
       status.textContent="Pro "+str(t)+" se snímek nepodařilo načíst. Zkus jiný čas nebo Obnovit.";
     }
     return false;
   } finally {
     if (current(id) && f===frameSerial && !pending) play.disabled=times.length<2;
   }
 }
 function advance() {
   if (playing) show((index+1)%times.length);
 }
 function resetRadar() {
   finishDrag(false);
   stop();
   serial++;
   cancelFrame();
   abort?.abort();
   box.replaceChildren();
   lastSuccess=0;
 }
 async function reload(){resetRadar();const id=serial;abort=new AbortController();const ctl=abort;times=[];pending=true;range.min=range.max=range.value="0";range.removeAttribute("aria-valuetext");controls(false);$("observed").setAttribute("aria-pressed",mode==="obs");$("predicted").setAttribute("aria-pressed",mode==="model");
 $("radar-info").textContent="";if(!navigator.onLine){status.textContent="Offline. Aktuální mapa srážek není k dispozici.";pending=false;return}legend();status.textContent=mode==="obs"?"Hledám nejnovější ověřený snímek ČHMÚ…":"Načítám časovou osu modelu GDPS…";
 const now=Date.now();try{if(mode==="obs"){for(const t of observedCandidates(now)){if(!current(id))return;try{const im=await picture(observedURL(t),680,460,false,ctl.signal);if(!current(id))return;if(Date.now()-t>20*60000)break;displayObserved(im,t);clearBusy();return}catch{}}throw Error("No observed data")}const timer=setTimeout(()=>ctl.abort(),22000);let xml;try{const response=await fetch(capabilitiesURL,{signal:ctl.signal,credentials:"omit",cache:"no-store",referrerPolicy:"no-referrer"});if(!response.ok)throw Error("WMS");xml=await response.text();if(xml.length>250000)throw Error("Invalid metadata")}finally{clearTimeout(timer)}if(!current(id))return;const m=modelTimeline(xml,now);run=m.run;times=m.times;range.max=String(times.length-1);await show(0);if(current(id))clearBusy();
 }catch{if(!current(id))return;box.replaceChildren();status.textContent=mode==="obs"?"Čerstvý radar není dostupný (limit 20 minut). Absence snímku neznamená sucho.":"Časová osa modelu není dostupná. Nezobrazujeme odhadnuté snímky.";clearBusy()}}
 function displayObserved(image, time) {
   times=Array.from({length:13},(_,i)=>time-(12-i)*step);
   range.max="12";
   range.value="12";
   index=12;
   display(image,time);
 }
 // Check for a newer rain frame on the same foreground cadence as lightning.
 // Keep the last measured frame and its own time while a replacement is pending.
 async function refreshRain(signal) {
   if (!times.length && (!pending || abort?.signal.aborted)) return reload();
   if (pending || mode!=="obs" || !onScreen || playing) return;
   const id=serial, frame=frameSerial;
   for (const t of observedCandidates(Date.now())) {
     if (t<=lastSuccess || signal.aborted || !current(id) || frame!==frameSerial) return;
     try {
       const image=await picture(observedURL(t),680,460,false,signal);
       if (!signal.aborted && current(id) && frame===frameSerial && Date.now()-t<=20*60000) {
         displayObserved(image,t);
         controls(true);
       }
       return;
     } catch { /* The newest five-minute file may still be publishing. */ }
   }
 }
 const stopLightning = setupLightning(mapBox, timeOf, picture, () => {
   mode = "obs";
   reload();
 }, refreshRain, () => {
   // Live can open while the initial observed frame is still searching older candidates.
   if (pending) {
     serial++;
     abort.abort();
   }
 });
 function flip(next){if(mode===next)return;stopLightning();mode=next;reload()}
 $("radar-open").onclick=()=>{onScreen=!onScreen;panel.hidden=!onScreen;$("radar-open").setAttribute("aria-expanded",String(onScreen));$("radar-open").textContent=onScreen?"Skrýt mapu":"Otevřít radar";if(onScreen)reload();else {stopLightning();resetRadar()}};
 $("radar-reload").onclick=()=>{canvasAllowed=true;reload()};$("observed").onclick=()=>flip("obs");$("predicted").onclick=()=>flip("model");
 range.onpointerdown=e=>{if (!range.disabled && !drag && e.button===0) drag={pointerId:e.pointerId}};
 range.oninput=()=>{stopLightning();stop();show(+range.value)};
 range.onchange=range.onblur=range.onkeydown=()=>finishDrag();
 // Release can land outside the slider.
 const release=e=>{if (drag?.pointerId===e.pointerId) finishDrag()};
 addEventListener("pointerup",release,true);
 addEventListener("pointercancel",release,true);
 play.onclick=()=>{
   if (playing) return pause();
   if (play.disabled || !times.length || pending) return;
   stopLightning();
   playing=true;
   play.textContent="Pozastavit";
   play.setAttribute("aria-pressed","true");
   advance();
 };
 addEventListener("offline",()=>{if(onScreen)reload()});
 addEventListener("online",()=>{if(onScreen&&!pending&&!$("live-map").open)reload()});
 document.addEventListener("visibilitychange",()=>{if(document.hidden){finishDrag();pause()}else if(onScreen&&(mode==="obs"&&times.length&&Date.now()-times[times.length-1]>20*60000||mode==="model"&&times.length&&times[times.length-1]<Date.now()))reload()});
 setInterval(()=>{if(!onScreen||document.hidden||$("live-map").open||pending||!times.length)return;if(mode==="obs"&&Date.now()-times[times.length-1]>20*60000||mode==="model"&&times[times.length-1]<Date.now())reload()},60000);
 updatePin(selected);return {updatePin};
}
