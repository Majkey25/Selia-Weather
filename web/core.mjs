const finite = Number.isFinite;
export const HOME = Object.freeze({name:"Zlín",lat:49.23,lon:17.67,country:"CZ"});
export const validPlace=p=>p&&typeof p.name==="string"&&p.name.trim().length>0&&p.name.length<=220&&finite(p.lat)&&finite(p.lon)&&Math.abs(p.lat)<=90&&Math.abs(p.lon)<=180;
export const samePlace=(a,b)=>a?.lat===b?.lat&&a?.lon===b?.lon;
export const modelFor=(p,preferred)=>preferred==="chmi"&&p.country==="CZ"?"chmi":"best";
export function makeURL(p,model) {
  if(!validPlace(p))throw Error("Neplatné místo");
  const url=new URL("https://api.open-meteo.com/v1/forecast");
  const params={latitude:p.lat.toFixed(3),longitude:p.lon.toFixed(3),timezone:"auto",timeformat:"unixtime",forecast_days:model==="chmi"?"2":"7",current:"temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m",hourly:"temperature_2m,weather_code,wind_speed_10m,precipitation,precipitation_probability",daily:"weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum"};
  if(model==="chmi"){params.models="chmi_aladin_cz_1km";params.hourly="temperature_2m,weather_code,wind_speed_10m,precipitation";}
  for(const [k,v] of Object.entries(params))url.searchParams.set(k,v);
  return url;
}
export function validateData(d){
  if(!d||!d.current||!finite(d.current.time)||!finite(d.current.temperature_2m)||!d.hourly||!d.daily||typeof d.timezone!=="string")return false;
  try{new Intl.DateTimeFormat("cs",{timeZone:d.timezone});}catch{return false;}
  return [[d.hourly,["temperature_2m","weather_code"]],[d.daily,["weather_code","temperature_2m_min","temperature_2m_max","precipitation_sum"]]].every(([group,keys])=>Array.isArray(group.time)&&group.time.length>0&&group.time.every(finite)&&keys.every(k=>Array.isArray(group[k])&&group[k].length===group.time.length&&group[k].every(v=>v===null||finite(v))));
}
export const metric=(v,unit,digits=0)=>finite(v)?v.toLocaleString("cs-CZ",{maximumFractionDigits:digits})+unit:"—";
const codes=[[0,"Jasno"],[1,"Skoro jasno"],[2,"Polojasno"],[3,"Zataženo"],[45,"Mlha"],[48,"Mrznoucí mlha"],[51,"Slabé mrholení"],[53,"Mrholení"],[55,"Silné mrholení"],[56,"Mrznoucí mrholení"],[57,"Silné mrznoucí mrholení"],[61,"Slabý déšť"],[63,"Déšť"],[65,"Silný déšť"],[66,"Mrznoucí déšť"],[67,"Silný mrznoucí déšť"],[71,"Slabé sněžení"],[73,"Sněžení"],[75,"Silné sněžení"],[77,"Sněhová zrna"],[80,"Slabé přeháňky"],[81,"Přeháňky"],[82,"Silné přeháňky"],[85,"Sněhové přeháňky"],[86,"Silné sněhové přeháňky"],[95,"Bouřky"],[96,"Bouřky s kroupami"],[99,"Silné bouřky s kroupami"]];
const lookup=new Map(codes);export const sky=c=>lookup.get(c)??"Neuvedeno";
export function hourRows(d,now=Date.now()){const start=Math.floor(now/3600000)*3600;return d.hourly.time.map((t,i)=>({t,temp:d.hourly.temperature_2m[i],code:d.hourly.weather_code[i],wind:d.hourly.wind_speed_10m?.[i],rain:d.hourly.time[i+1]===t+3600?d.hourly.precipitation?.[i+1]:null,pop:d.hourly.time[i+1]===t+3600?d.hourly.precipitation_probability?.[i+1]:null})).filter(x=>x.t>=start&&x.t<start+86400);}
export const cacheAge=(stamp,now=Date.now())=>finite(stamp)&&stamp>0&&stamp<=now+300000?Math.max(0,now-stamp):Infinity;
export const providerName=m=>m==="chmi"?"ČHMÚ ALADIN 1 km přes Open-Meteo":"Open-Meteo Best Match";
export function glyph(code) {
  if (!Number.isFinite(code)) return "·";
  if (code===0) return "☀"; if(code<=2) return "⛅"; if(code===3) return "☁";
  if(code<=48) return "≋"; if(code>=95) return "ϟ";
  if((code>=71&&code<=77)||code===85||code===86) return "❄";
  return "☂";
}
export function dateKey(ts,zone){return new Intl.DateTimeFormat("sv-SE",{timeZone:zone,year:"numeric",month:"2-digit",day:"2-digit"}).format(new Date(ts*1000));}
export function hoursForDay(d,ts){
 const group=d.hourly, fmt=new Intl.DateTimeFormat("sv-SE",{timeZone:d.timezone,year:"numeric",month:"2-digit",day:"2-digit"}),key=fmt.format(new Date(ts*1000));
 return group.time.flatMap((t,i)=>fmt.format(new Date(t*1000))===key?[{t,temp:group.temperature_2m[i],code:group.weather_code[i],wind:group.wind_speed_10m?.[i],rain:group.time[i+1]===t+3600?group.precipitation?.[i+1]:null,pop:group.time[i+1]===t+3600?group.precipitation_probability?.[i+1]:null}]:[]);
}
