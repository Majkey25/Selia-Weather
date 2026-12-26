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

import {rainWindow, readSnapshot, savedCity} from "./core.mjs";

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
