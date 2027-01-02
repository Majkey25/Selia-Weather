import test from "node:test";import assert from "node:assert/strict";import {HOME,validPlace,modelFor,makeURL,validateData,metric,sky,hourRows,cacheAge,hoursForDay,glyph} from "./core.mjs";
import {canRefreshPlace} from "./core.mjs";
test("offline refresh only reuses the same named location",()=>{
  const place={name:"Praha",country:"CZ",lat:50.08,lon:14.42};
  assert.ok(canRefreshPlace({place},{...place}));
  assert.ok(!canRefreshPlace(null,place));
  for(const change of [{name:"Moje poloha"},{lat:50.1},{lon:14.4},{country:""}]){
    assert.ok(!canRefreshPlace({place},{...place,...change}));
  }
});
const t=1800000000;
const fixture={timezone:"Europe/Prague",current:{time:t,temperature_2m:0},hourly:{time:[t,t+3600],temperature_2m:[0,null],weather_code:[3,null]},daily:{time:[t],weather_code:[3],temperature_2m_min:[-4],temperature_2m_max:[2],precipitation_sum:[0]}};
test("region, coordinates and documented model ID",()=>{assert.equal(modelFor(HOME,"chmi"),"chmi");assert.equal(modelFor({...HOME,country:"US"},"chmi"),"best");assert.equal(makeURL(HOME,"chmi").searchParams.get("models"),"chmi_aladin_cz_1km");assert.equal(makeURL(HOME,"best").searchParams.get("forecast_days"),"7");assert.ok(!validPlace({...HOME,lat:91}));assert.throws(()=>makeURL({...HOME,lon:181},"best"));});
test("null never becomes dry or zero",()=>{assert.equal(metric(null," mm"),"—");assert.equal(metric(0," mm"),"0 mm");assert.equal(sky(null),"Neuvedeno");assert.equal(sky(95),"Bouřky")});
test("fail closed on malformed weather and invalid zones",()=>{assert.ok(validateData(fixture));assert.ok(!validateData({...fixture,timezone:"Bad/Timezone"}));assert.ok(!validateData({...fixture,daily:{}}));assert.ok(!validateData({...fixture,current:{time:t,temperature_2m:null}}));assert.ok(!validateData({...fixture,hourly:{...fixture.hourly,temperature_2m:[]}}))});
test("forecast windows use absolute timestamps and omit expired values",()=>{assert.equal(hourRows(fixture,t*1000).length,2);assert.equal(hourRows(fixture,(t+3600)*1000)[0].temp,null);assert.equal(hourRows(fixture,(t+7200)*1000).length,0);assert.equal(cacheAge(t*1000,t*1000+3700),3700);assert.equal(cacheAge(t*1000,t*1000-360000),Infinity)});

import {observedURL,observedCandidates,modelTimes,modelImage,point} from "./radar.mjs";
test("radar time handling: observed vs model, stale references and URL integrity",()=>{
  const now=Date.parse("2026-12-24T14:06:22Z"), frames=observedCandidates(now);assert.ok(frames.length>=3);assert.ok(frames.every(t=>t<=now&&now-t<=20*60000));
  assert.match(observedURL(frames[0]),/20261224\.1405\.0\.png$/);assert.throws(()=>observedURL(now));const run=Date.parse("2026-12-24T00:00:00Z");
  const times=modelTimes("2026-12-24T13:00:00Z,2026-12-24T16:00:00Z,2026-12-24T15:00:00Z,2026-12-24T16:00:00Z",run,now);
  assert.deepEqual(times,[Date.parse("2026-12-24T15:00:00Z"),Date.parse("2026-12-24T16:00:00Z")]);assert.deepEqual(modelTimes("2026-12-24T17:00:00Z",now-37*3600000,now),[]);const u=new URL(modelImage(times[0],run));assert.equal(u.searchParams.get("dim_reference_time"),"2026-12-24T00:00:00Z");assert.equal(u.searchParams.get("styles"),"PRECIPMM-LINEAR");
  assert.ok(point(HOME).every((n,i)=>n>0&&n<[598,378][i]));
});
test("hourly and daily detail keep null unknown; associate totals with following endpoint",()=>{
 const time=Date.parse("2026-12-24T12:00:00Z")/1000, data={...fixture,hourly:{time:[time,time+3600,time+10800],temperature_2m:[1,2,3],weather_code:[3,2,1],precipitation:[0,0.6,5],precipitation_probability:[1,30,null],wind_speed_10m:[20,null,0]}};
 const hs=hourRows(data,time*1000);assert.equal(hs[0].rain,0.6);assert.equal(hs[1].rain,null);assert.equal(hs[0].pop,30);assert.equal(hs[2].wind,0);assert.equal(hoursForDay(data,time)[0].rain,0.6);assert.equal(glyph(null),"·");assert.equal(glyph(71),"❄");
});

import {rainWindow, readSnapshot, savedCity, snowOutlook, snowDepthCm} from "./core.mjs";

test("snow depth uses the instant and shows only future peaks in local days, including melt",()=>{
  for (const model of ["chmi","best"]) {
    const params = makeURL(HOME,model).searchParams;
    for (const group of ["current","hourly"]) {
      assert.ok(params.get(group).split(",").includes("snow_depth"));
      assert.ok(params.get(group).split(",").includes("wind_gusts_10m"));
    }
  }
  const time = Date.parse("2027-01-02T21:00Z")/1000;
  const hourly = {time:[time-3600,time,time+3600,time+7200,time+10800],
    temperature_2m:[0,0,0,0,0],weather_code:[3,3,3,3,3],snow_depth:[1,0.08,0.12,null,0]};
  const data = {timezone:"Europe/Prague",current:{time,snow_depth:0},hourly};
  assert.equal(hourRows(data,time*1000)[0].snow,8);
  assert.deepEqual(snowOutlook(data,time*1000,false),{depth:0,asOf:time,
    days:[{time:time+3600,cm:12},{time:time+10800,cm:0}]});
  const next = snowOutlook(data,(time+3600)*1000,false);
  assert.equal(next.depth,12);
  assert.equal(next.asOf,time+3600);
  data.current.snow_depth = 0.125;
  assert.equal(snowOutlook(data,time*1000,false).depth,12.5);
  assert.equal(snowOutlook(data,(time+3600)*1000,true).depth,12);
  assert.equal(snowOutlook(data,(time+7200)*1000,true),null);
  assert.equal(snowOutlook(data,(time+7200)*1000,false),null);
  for (const bad of [null,undefined,-1,Infinity,"0.1"]) assert.equal(snowDepthCm(bad),null);
});

test("the current interval can start on a fractional UTC hour and gaps do not imply dry weather",()=>{
  const start = t + 1800;
  const hourly = {
    time:[start,start+3600,start+7200,start+14400], temperature_2m:[0,1,2,3], weather_code:[61,61,61,61],
    precipitation:[8,2,1,4], precipitation_probability:[10,90,65,25], wind_gusts_10m:[2,33,40,26]
  };
  const rows = hourRows({hourly},(start+2500)*1000);
  assert.equal(rows[0].t,start);
  assert.equal(rows[0].gust,33);
  assert.equal(rows[0].pop,90);
  assert.equal(rows[2].gust,null);
  assert.equal(rows[2].rain,null);
  assert.deepEqual(rainWindow(rows),{first:0,end:start+7200,total:3});
  assert.equal(rainWindow(rows.slice(2)),null);
  assert.equal(hourRows({hourly},(start-90000)*1000).length,0);
});

test("reject malformed intervals, imported model mismatches and device positions",()=>{
  const snapshot = {place:HOME,stamp:Date.now(),actual:"best",preferred:"best",data:fixture};
  assert.ok(readSnapshot(snapshot));
  assert.equal(readSnapshot({...snapshot,actual:"chmi"}),null);
  assert.equal(savedCity({...HOME,country:""}),null);
  assert.equal(readSnapshot({...snapshot,place:{...HOME,name:"Moje poloha"}}),null);
  for (const bad of [{time:[t,t]},{precipitation_probability:[130,10]},{wind_gusts_10m:[5]},{precipitation:[0,-1]}]) {
    assert.equal(validateData({...fixture,hourly:{...fixture.hourly,...bad}}),false);
  }
  assert.equal(makeURL(HOME,"best").searchParams.get("hourly").includes("wind_gusts_10m"),true);
});

test("hourly weather symbols follow precipitation onset and clearing in both views",()=>{
  const start = Date.parse("2026-10-10T09:00Z")/1000;
  const hourly = {
    time:[start,start+3600,start+7200], temperature_2m:[14,13,14], weather_code:[0,61,3],
    precipitation:[0,2,0], cloud_cover:[10,56,86]
  };
  const data = {...fixture,hourly};
  for (const list of [hourRows(data,start*1000),hoursForDay(data,start)]) {
    assert.deepEqual(list.map(r=>[r.code,r.rain]),[[61,2],[2,0],[3,null]]);
  }
  delete hourly.cloud_cover;
  assert.equal(hourRows(data,start*1000)[1].code,null);
  hourly.time[1]+=60;
  assert.equal(hourRows(data,start*1000)[0].code,0);
});

async function forecastPage(t) {
  const events = new EventTarget(), elements = new Map();
  const presses = [];
  class Element {
    children = [];
    dataset = {};
    classList = {toggle(){}, remove(){}};
    get childElementCount() { return this.children.length; }
    append(...nodes) { this.children.push(...nodes); }
    prepend(node) { this.children.unshift(node); node.parent = this; }
    remove() { this.parent.children.splice(this.parent.children.indexOf(this),1); }
    replaceChildren(...nodes) { this.children = nodes; }
    setAttribute(key,value) {
      if (key==="aria-pressed") presses.push(this);
      this[key] = String(value);
    }
    getAttribute(key) { return this[key] ?? null; }
    removeAttribute(key) { delete this[key]; }
    focus() {}
    querySelector() { return new Element(); }
    querySelectorAll(selector) {
      if (selector==="details[open]") return this.children.filter(d=>d.open);
      if (selector===".hour") return this.children[0].children.filter(b=>b.className==="hour");
      throw Error(selector);
    }
  }
  const get = id => {
    if (!elements.has(id)) elements.set(id,new Element());
    return elements.get(id);
  };
  for (const mode of ["temp","rain","wind"]) {
    const b = new Element();
    b.dataset.mode = mode;
    get("modes").append(b);
  }
  const start = fixture.current.time, time = Array.from({length:25},(_,i)=>start+3600*i);
  const zeros = time.map(()=>0);
  const data = {...fixture,hourly:{time,temperature_2m:zeros,weather_code:zeros,precipitation:zeros}};
  let now = start*1000-60000;
  t.mock.method(Date,"now",()=>now);
  const addEventListener = events.addEventListener.bind(events), network = {onLine:true};
  const fire = type=>events.dispatchEvent(new Event(type));
  const globals = {
    addEventListener, navigator:network, window:{scrollTo(){}}, setInterval:cb=>addEventListener("tick",cb),
    document:{addEventListener,getElementById:get,querySelector:get,createElement:()=>new Element(),createElementNS:()=>new Element()},
    fetch:async()=>({ok:network.onLine,json:async()=>({...data,current:{...data.current,temperature_2m:8}})})
  };
  for (const [key,value] of Object.entries(globals)) {
    const saved = Object.getOwnPropertyDescriptor(globalThis,key);
    Object.defineProperty(globalThis,key,{configurable:true,value});
    t.after(()=>saved ? Object.defineProperty(globalThis,key,saved) : delete globalThis[key]);
  }
  await import("./app.mjs?"+encodeURIComponent(t.name));
  const forecast = {place:HOME,stamp:now,preferred:"best",actual:"best",data};
  const file = {text:async()=>JSON.stringify({version:1,forecast})};
  await get("open").onchange({target:{files:[file]}});
  assert.equal(get("temp").textContent,"0°");
  const hours = ()=>get("hours").querySelectorAll(".hour");
  return {get,hours,network,fire,presses,data,advance:ms=>{ now+=ms; }};
}

test("wind and gusts use separate current values and snow details disappear after refresh", async t => {
  const {get,data,advance,fire} = await forecastPage(t);
  assert.equal(get("snow").hidden,true);
  assert.equal(get("gust").textContent,"—");
  data.current = {...data.current,wind_speed_10m:30,wind_gusts_10m:70,snow_depth:0.08};
  data.hourly.snow_depth = data.hourly.time.map(()=>0.12);
  await get("refresh").onclick();
  assert.equal(get("wind").textContent,"30 km/h");
  assert.equal(get("gust").textContent,"70 km/h");
  assert.equal(get("snow").hidden,false);
  assert.equal(get("depths").children[0].children[1].textContent,"8 cm");
  assert.match(get("hour-detail").textContent,/výška sněhu 12 cm/);
  data.hourly.snow_depth.fill(null);
  data.current.snow_depth = 0;
  await get("refresh").onclick();
  assert.equal(get("snow").hidden,true);
  assert.equal(get("depths").children.length,0);
  advance(3*3600000);
  fire("tick");
  assert.equal(get("gust").textContent,"—");
});

test("hour selection updates only the changed buttons and survives chart switches", async t => {
  const {get,hours,presses} = await forecastPage(t);
  const panel = get("hours"), cells = hours(), [temp,rain,wind] = get("modes").children;
  const plot = panel.children[0].children[0];
  panel.scrollLeft = 321;
  assert.equal(cells.length,24);
  for (let i=1;i<cells.length;i++) {
    presses.length = 0;
    cells[i].onclick();
    assert.deepEqual(presses.map(b=>cells.indexOf(b)),[i-1,i]);
    assert.equal(cells[i-1]["aria-pressed"],"false");
    assert.equal(cells[i]["aria-pressed"],"true");
    assert.equal(get("hour-detail").textContent,cells[i]["aria-label"]);
  }
  const last = cells.at(-1);
  presses.length = 0;
  last.onclick();
  assert.equal(presses.length,0);
  for (const [mode,top,bottom] of [[rain,"0 mm","—"],[wind,"—","—"],[temp,"0°","0 mm"]]) {
    presses.length = 0;
    mode.onclick();
    assert.equal(presses.length,2);
    assert.equal(mode["aria-pressed"],"true");
    assert.equal(panel["aria-label"],get("legend").textContent);
    assert.equal(panel.scrollLeft,321);
    assert.ok(hours().at(-1)===last);
    assert.equal(last["aria-pressed"],"true");
    assert.equal(last.children[2].textContent,top);
    assert.equal(last.children[3].textContent,bottom);
    assert.equal(get("hour-detail").textContent,last["aria-label"]);
  }
  presses.length = 0;
  temp.onclick();
  assert.equal(presses.length,0);
  assert.ok(panel.children[0].children[0]===plot);
});

test("cached charts follow refreshed values and fall back when the selected hour disappears", async t => {
  const {get,hours,data,fire,advance} = await forecastPage(t);
  const [temp,rain,wind] = get("modes").children;
  hours()[3].onclick();
  rain.onclick();
  temp.onclick();
  data.hourly.temperature_2m = data.hourly.time.map(()=>12);
  data.hourly.precipitation = data.hourly.time.map(()=>0.5);
  await get("refresh").onclick();
  assert.equal(hours()[3]["aria-pressed"],"true");
  assert.match(get("hour-detail").textContent,/12 °C/);
  rain.onclick();
  assert.equal(hours()[3].children[2].textContent,"0,5 mm");
  assert.equal(get("hours").children[0].children[0].childElementCount,24);
  advance(5*3600000);
  await get("refresh").onclick();
  assert.equal(hours()[0]["aria-pressed"],"true");
  assert.equal(get("hour-detail").textContent,hours()[0]["aria-label"]);
  advance(24*3600000);
  fire("tick");
  wind.onclick();
  assert.equal(hours().length,0);
  assert.equal(get("hours").children[0].childElementCount,0);
  assert.equal(get("hour-detail").textContent,"Pro příští hodiny nejsou dostupná data.");
});

test("connectivity changes and repeated refresh failures keep the selected hour and open day", async t => {
  const {get,hours,network,fire} = await forecastPage(t);
  const selected = hours()[3], day = get("days").children[0], icon = get(".hero-sky").children[0];
  selected.onclick();
  day.open = true;
  day.ontoggle();
  network.onLine = false;
  fire("offline");
  assert.match(get("status").textContent,/Offline/);
  for (let i=0;i<2;i++) {
    await get("refresh").onclick();
    assert.match(get("status").textContent,/nezdařilo/);
  }
  network.onLine = true;
  fire("online");
  assert.doesNotMatch(get("status").textContent,/Offline/);
  assert.ok(hours()[3]===selected);
  assert.ok(get("days").children[0]===day);
  assert.ok(get(".hero-sky").children[0]===icon);
  assert.equal(selected["aria-pressed"],"true");
});

test("a new snapshot, first interval start, cache age and hour rollover update the forecast", async t => {
  const {get,hours,network,fire,advance} = await forecastPage(t);
  hours()[3].onclick();
  await get("refresh").onclick();
  assert.equal(get("temp").textContent,"8°");
  assert.doesNotMatch(get("status").textContent,/nezdařilo|Uložená/);
  assert.equal(get("outlook").textContent,"");
  advance(60000); // The same 24 dry intervals now cover the present.
  fire("tick");
  assert.match(get("outlook").textContent,/Bez srážek/);
  const first = hours()[0];
  advance(59*60000);
  fire("tick");
  assert.match(get("status").textContent,/Uložená/);
  assert.ok(hours()[0]===first);
  advance(60000);
  network.onLine = false;
  fire("offline");
  assert.equal(hours()[2]["aria-pressed"],"true");
  advance(3600000);
  fire("tick");
  assert.equal(get("temp").textContent,"8°");
  advance(1);
  fire("tick");
  assert.equal(get("temp").textContent,"—");
});
