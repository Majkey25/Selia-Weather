import test from "node:test";import assert from "node:assert/strict";import {HOME,validPlace,modelFor,makeURL,validateData,metric,sky,hourRows,cacheAge,hoursForDay,glyph} from "./core.mjs";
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
