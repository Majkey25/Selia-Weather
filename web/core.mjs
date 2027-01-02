const finite = Number.isFinite;
export const HOME = Object.freeze({name:"Zlín",lat:49.23,lon:17.67,country:"CZ"});
export const validPlace=p=>p&&typeof p.name==="string"&&p.name.trim().length>0&&p.name.length<=220&&finite(p.lat)&&finite(p.lon)&&Math.abs(p.lat)<=90&&Math.abs(p.lon)<=180;
export const samePlace=(a,b)=>a?.lat===b?.lat&&a?.lon===b?.lon;
export const canRefreshPlace=(record,p)=>!!record && samePlace(record.place,p) &&
  record.place.name===p.name && record.place.country===p.country;
export const modelFor=(p,preferred)=>preferred==="chmi"&&p.country==="CZ"?"chmi":"best";
export function makeURL(p,model) {
  if(!validPlace(p))throw Error("Neplatné místo");
  const url=new URL("https://api.open-meteo.com/v1/forecast");
  const params={latitude:p.lat.toFixed(3),longitude:p.lon.toFixed(3),timezone:"auto",timeformat:"unixtime",forecast_days:model==="chmi"?"2":"7",current:"temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,wind_gusts_10m,snow_depth,is_day",hourly:"temperature_2m,weather_code,wind_speed_10m,wind_gusts_10m,snow_depth,is_day,cloud_cover,precipitation,precipitation_probability",daily:"weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum"};
  if(model==="chmi"){params.models="chmi_aladin_cz_1km";params.hourly="temperature_2m,weather_code,wind_speed_10m,wind_gusts_10m,snow_depth,is_day,cloud_cover,precipitation";}
  for(const [k,v] of Object.entries(params))url.searchParams.set(k,v);
  return url;
}
export function validateData(d){
  if(!d||!d.current||!finite(d.current.time)||!finite(d.current.temperature_2m)||!d.hourly||!d.daily||typeof d.timezone!=="string")return false;
  if (!d.timezone || !validTime(d.current.time) || d.hourly.time?.length > 240 || d.daily.time?.length > 10) return false;
  try { formatters(d.timezone); } catch { return false; }
  for (const field of ["wind_speed_10m","wind_gusts_10m","is_day","cloud_cover","precipitation","precipitation_probability"]) {
    const values=d.hourly[field];
    if (values == null) continue;
    if (!Array.isArray(values) || values.length !== d.hourly.time?.length ||
        !values.every(v=>v===null || (finite(v) && v>=0 && (!["precipitation_probability","cloud_cover"].includes(field) || v<=100)))) return false;
  }
  return [[d.hourly,["temperature_2m","weather_code"]],[d.daily,["weather_code","temperature_2m_min","temperature_2m_max","precipitation_sum"]]].every(([group,keys])=>Array.isArray(group.time)&&group.time.length>0&&group.time.every((t,i)=>validTime(t) && (!i || t>group.time[i-1]))&&keys.every(k=>Array.isArray(group[k])&&group[k].length===group.time.length&&group[k].every(v=>v===null||finite(v))));
}
const numbers = [0,1].map(maximumFractionDigits=>new Intl.NumberFormat("cs-CZ",{maximumFractionDigits}));
export const metric=(v,unit,digits=0)=>finite(v)?numbers[digits].format(v)+unit:"—";
const codes=[[0,"Jasno"],[1,"Skoro jasno"],[2,"Polojasno"],[3,"Zataženo"],[45,"Mlha"],[48,"Mrznoucí mlha"],[51,"Slabé mrholení"],[53,"Mrholení"],[55,"Silné mrholení"],[56,"Mrznoucí mrholení"],[57,"Silné mrznoucí mrholení"],[61,"Slabý déšť"],[63,"Déšť"],[65,"Silný déšť"],[66,"Mrznoucí déšť"],[67,"Silný mrznoucí déšť"],[71,"Slabé sněžení"],[73,"Sněžení"],[75,"Silné sněžení"],[77,"Sněhová zrna"],[80,"Slabé přeháňky"],[81,"Přeháňky"],[82,"Silné přeháňky"],[85,"Sněhové přeháňky"],[86,"Silné sněhové přeháňky"],[95,"Bouřky"],[96,"Bouřky s kroupami"],[99,"Silné bouřky s kroupami"]];
const lookup=new Map(codes);export const sky=c=>lookup.get(c)??"Neuvedeno";
const validTime = t => Number.isSafeInteger(t) && Math.abs(t) < 8640000000000;
let lastZone;
export function formatters(zone) {
  if (lastZone && lastZone.zone === zone) return lastZone;
  const make = (options, locale="cs-CZ") => new Intl.DateTimeFormat(locale, {timeZone:zone, ...options}).format;
  lastZone = {
    zone,
    clock: make({hour:"2-digit", minute:"2-digit", hourCycle:"h23"}),
    day: make({weekday:"short", day:"numeric", month:"numeric"}),
    key: make({year:"numeric", month:"2-digit", day:"2-digit"}, "sv-SE")
  };
  return lastZone;
}

// Open-Meteo reports clouds and fog at the instant, but precipitation in the preceding hour.
function intervalCode(start, clouds, end) {
  const wet = c => c>=51 && c<=99 && lookup.has(c);
  if (wet(end)) return end;
  if (!wet(start)) return start;
  if (!finite(clouds)) return null;
  return clouds<20 ? 0 : clouds<50 ? 1 : clouds<80 ? 2 : 3;
}

// Snow depth is an instantaneous model estimate in metres, not accumulated snowfall.
export function snowDepthCm(metres) {
  if (!finite(metres) || metres < 0) return null;
  const cm = metres * 100;
  return finite(cm) ? cm : null;
}

export function snowOutlook(data, now, expired) {
  const {hourly, current} = data;
  let depth = expired ? null : snowDepthCm(current.snow_depth);
  let asOf = current.time;
  const peaks = new Map();
  const key = formatters(data.timezone).key;
  hourly.time.forEach((time,i)=>{
    const cm = snowDepthCm(hourly.snow_depth?.[i]);
    if (cm === null) return;
    if (time*1000 <= now) {
      if ((time+3600)*1000 > now && (depth === null || time > asOf)) {
        depth = cm;
        asOf = time;
      }
      return;
    }
    if (time <= current.time) return;
    const day = key(time*1000);
    if (!peaks.has(day) || cm > peaks.get(day).cm) peaks.set(day,{time,cm});
  });
  const days = [...peaks.values()];
  return depth > 0 || days.some(day=>day.cm>0) ? {depth,asOf,days} : null;
}

// Rain, probability and peak gusts refer to the hour ending at the next timestamp.
function row(group, i) {
  const t = group.time[i];
  const next = group.time[i+1] === t + 3600;
  return {t, temp:group.temperature_2m[i], code:intervalCode(group.weather_code[i],group.cloud_cover?.[i],next ? group.weather_code[i+1] : null),
    wind:group.wind_speed_10m?.[i],
    snow:snowDepthCm(group.snow_depth?.[i]),
    night:group.is_day?.[i] === 0,
    gust:next ? group.wind_gusts_10m?.[i+1] ?? null : null,
    rain:next ? group.precipitation?.[i+1] ?? null : null,
    pop:next ? group.precipitation_probability?.[i+1] ?? null : null};
}

export function hourRows(d, now=Date.now()) {
  const start = now / 1000;
  const group = d.hourly;
  const first = group.time.findIndex(t=>t+3600>start);
  if (first < 0) return [];
  const rows = [];
  const limit = Math.min(start, group.time[first]) + 86400;
  for (let i=first; i<group.time.length && group.time[i]<limit && rows.length<24; i++) rows.push(row(group,i));
  return rows;
}

export function rainWindow(rows) {
  const first = rows.findIndex(h=>h.rain>0);
  if (first < 0) return null;
  let end = rows[first].t;
  let total = 0;
  for (let i=first; i<rows.length && rows[i].t===end && rows[i].rain>0; i++) {
    total += rows[i].rain;
    end += 3600;
  }
  return {first, end, total};
}

export const cacheAge=(stamp,now=Date.now())=>finite(stamp)&&stamp>0&&stamp<=now+300000?Math.max(0,now-stamp):Infinity;
export const providerName=m=>m==="chmi"?"ČHMÚ ALADIN 1 km přes Open-Meteo":"Open-Meteo Best Match";
export function glyph(code) {
  if (!Number.isFinite(code)) return "·";
  if (code===0) return "☀"; if(code<=2) return "⛅"; if(code===3) return "☁";
  if(code<=48) return "≋"; if(code>=95) return "ϟ";
  if((code>=71&&code<=77)||code===85||code===86) return "❄";
  return "☂";
}
export function dateKey(ts,zone) { return formatters(zone).key(ts*1000); }
export function hoursForDay(d, ts) {
  const key = formatters(d.timezone).key;
  const day = key(ts*1000);
  const rows = [];
  d.hourly.time.forEach((t,i)=>{ if(key(t*1000)===day) rows.push(row(d.hourly,i)); });
  return rows;
}

export function savedCity(p) {
  if (!validPlace(p) || p.name === "Moje poloha" || !/^[A-Z]{2}$/.test(p.country)) return null;
  return {name:p.name, lat:p.lat, lon:p.lon, country:p.country};
}

export function readSnapshot(value) {
  const place = savedCity(value?.place);
  if (!place || !Number.isFinite(cacheAge(value.stamp)) || !validateData(value.data) ||
      !["best","chmi"].includes(value.preferred) || !["best","chmi"].includes(value.actual) ||
      modelFor(place,value.preferred) !== value.preferred ||
      (value.actual === "chmi" && value.preferred !== "chmi")) return null;
  return {place, data:value.data, stamp:value.stamp, actual:value.actual, preferred:value.preferred};
}
