import {setupRadar} from "./radar.mjs?v=8";
import {
  HOME, validPlace, samePlace, canRefreshPlace, modelFor, makeURL, validateData, metric, sky, hourRows,
  providerName, cacheAge, glyph, hoursForDay, formatters, rainWindow, savedCity, readSnapshot, snowOutlook
} from "./core.mjs?v=6";

const $ = id => document.getElementById(id);
const radar = setupRadar(null);
const presets = [
  {name:"Praha",lat:50.088,lon:14.42,country:"CZ"},
  {name:"Brno",lat:49.195,lon:16.61,country:"CZ"},
  {name:"Ostrava",lat:49.835,lon:18.283,country:"CZ"}, HOME
];
let place, record, request, lookup, saved = [], model = "best";
let selection = 0, mode = "temp", selectedTime, hourView, displayed;
let rows = [], fmt, stale = false, failed = false;

function el(tag, text, cls) {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}
function button(text, onClick) {
  const node = el("button", text);
  node.type = "button";
  node.onclick = onClick;
  return node;
}
function svg(tag, attrs, parent) {
  const node = document.createElementNS("http://www.w3.org/2000/svg",tag);
  for (const [k,v] of Object.entries(attrs)) node.setAttribute(k,v);
  parent?.append(node);
  return node;
}
function skyIcon(code, night) {
  const box = el("span", null, "icon");
  box.setAttribute("aria-hidden","true");
  if (sky(code) === "Neuvedeno") return box;
  const g = svg("svg",{viewBox:"0 0 100 100"},box);
  if (code <= 2) {
    const disk = svg("g",{transform:code ? "translate(61 34) scale(.8)" : "translate(50 50)"},g);
    if (night) svg("path",{fill:"#ffeab2",d:"M4 -32A32 32 0 1 0 32 8A28 28 0 0 1 4 -32"},disk);
    else {
      for (let i=0;i<8;i++) svg("path",{d:"M0 -34v-6",stroke:"#ffd679","stroke-width":5,"stroke-linecap":"round",transform:"rotate("+45*i+")"},disk);
      svg("circle",{r:27,fill:"#ffcb61"},disk);
    }
  }
  if (code>0) {
    svg("path",{d:"M27 67a17 17 0 0 1-1-34a23 23 0 0 1 44 6a14 14 0 1 1 4 28Z",
      fill:code<3?"#f6fcff":"#c3d6e5",stroke:"#9ebfd0","stroke-width":1.8,transform:code===3?"translate(0 10)":""},g);
    if (code>=95) svg("path",{fill:"#ffcd58",d:"M50 54H66L53 72H63L39 96L46 78H35Z"},g);
    else if (code>=51) {
      for (const x of [30,50,70]) {
        if (glyph(code)==="❄") svg("circle",{cx:x,cy:80,r:5,fill:"#79bcde"},g);
        else svg("path",{d:"M"+x+" 76l-5 11",stroke:"#54b6eb","stroke-width":5,"stroke-linecap":"round"},g);
      }
    } else if (code>=45) svg("path",{stroke:"#9ebfd0","stroke-width":5,d:"M15 76h70M23 86h55"},g);
  }
  return box;
}
function message(text, warn=false) {
  $("status").textContent = text;
  $("status").classList.toggle("warn",warn);
}
const clock = t => fmt.clock(t*1000);
const amount = value => metric(value," mm",1);
const speed = value => metric(value," km/h");

const depthLabel = cm => cm>0 && cm<0.1 ? "<0,1 cm" : metric(cm," cm",1);

function drawSnow(data, now, expired) {
  const outlook = snowOutlook(data, now, expired);
  const depths = $("depths");
  depths.replaceChildren();
  $("snow").hidden = !outlook;
  if (!outlook) return;
  function add(label,cm) {
    const row = el("div");
    row.append(el("span",label),el("strong",depthLabel(cm)));
    depths.append(row);
  }
  if (outlook.depth !== null) add("Stav v " + clock(outlook.asOf),outlook.depth);
  for (const {time,cm} of outlook.days) add(fmt.day(time*1000)+" · "+clock(time),cm);
}

function detail(h) {
  return [fmt.day(h.t*1000),clock(h.t)+"–"+clock(h.t+3600),sky(h.code),metric(h.temp," °C"),
    "srážky "+amount(h.rain), "pravděpodobnost "+metric(h.pop," %"),
    "vítr "+speed(h.wind), "nárazy "+speed(h.gust),
    h.snow>0 ? "výška sněhu "+depthLabel(h.snow) : null].filter(Boolean).join(" · ");
}
function buildMode() {
  const points = rows.map(r=>r[mode]).filter(Number.isFinite);
  const low = mode==="temp" && points.length ? Math.min(...points) : 0;
  const span = Math.max(1,...points.map(v=>v-low));
  const y = v => 43 - 36*(v-low)/span;
  const width = 70*rows.length;
  let chart;
  if (width) {
    chart = svg("svg",{class:"plot",viewBox:"0 0 "+width+" 50",preserveAspectRatio:"none","aria-hidden":true});
    rows.forEach((h,i)=>{
      const x = 35+70*i, value = h[mode], prev = rows[i-1];
      if (!Number.isFinite(value)) return;
      if (mode==="rain") {
        if (value>0) svg("rect",{x:x-10,y:y(value),width:20,height:Math.max(2,44-y(value)),rx:4},chart);
      } else {
        if (prev?.t+3600===h.t && Number.isFinite(prev[mode]))
          svg("line",{x1:x-70,y1:y(prev[mode]),x2:x,y2:y(value)},chart);
        svg("circle",{cx:x,cy:y(value),r:3.6},chart);
      }
    });
  }
  const values = rows.map(h=>{
    const top = mode==="temp" ? metric(h.temp,"°") : mode==="rain" ? amount(h.rain) : speed(h.wind);
    const bottom = mode==="temp" ? amount(h.rain) : mode==="rain" ? metric(h.pop," %") : speed(h.gust);
    return {top,bottom};
  });
  return {chart,values};
}
function drawMode() {
  const {track,cells,modes,current} = hourView;
  const next = modes[mode] ??= buildMode();
  current?.chart?.remove();
  if (next.chart) track.prepend(next.chart);
  next.values.forEach(({top,bottom},i)=>{
    if (top!==current?.values[i].top) cells[i].top.textContent = top;
    if (bottom!==current?.values[i].bottom) cells[i].bottom.textContent = bottom;
  });
  hourView.current = next;
  for (const b of $("modes").children) {
    const pressed = String(mode===b.dataset.mode);
    if (b.getAttribute("aria-pressed")!==pressed) b.setAttribute("aria-pressed",pressed);
  }
  const description = {temp:"Teplota a srážky",rain:"Srážky a pravděpodobnost",wind:"Vítr a nárazy v km/h"}[mode];
  $("hours").setAttribute("aria-label",description);
  $("legend").textContent = description;
}
for (const b of $("modes").children) b.onclick=()=>{
  if (!hourView || mode===b.dataset.mode) return;
  mode = b.dataset.mode;
  drawMode();
};
function drawHours() {
  const panel = $("hours"), offset = panel.scrollLeft;
  const track = el("div",null,"track"), selected = rows.find(h=>h.t===selectedTime) || rows[0];
  let active;
  const cells = rows.map(h=>{
    const label = detail(h);
    const cell = button("",()=>{
      if (cell!==active) {
        active.setAttribute("aria-pressed","false");
        cell.setAttribute("aria-pressed","true");
        active = cell;
        selectedTime = h.t;
      }
      // Refresh the live region even when the same hour is activated again.
      $("hour-detail").textContent = label;
    });
    cell.className = "hour";
    cell.setAttribute("aria-label",label);
    cell.setAttribute("aria-pressed",String(h===selected));
    if (h===selected) active = cell;
    const top = el("strong"), bottom = el("small");
    cell.append(el("small",clock(h.t)),skyIcon(h.code,h.night),top,bottom);
    track.append(cell);
    return {top,bottom};
  });
  // Only the three plots and their values vary within one set of hourly rows.
  hourView = {track,cells,modes:{}};
  drawMode();
  panel.replaceChildren(track);
  panel.scrollLeft = offset;
  selectedTime = selected?.t;
  $("hour-detail").textContent = active?.getAttribute("aria-label") ?? "Pro příští hodiny nejsou dostupná data.";
}

function drawDays(data, today) {
  const days = $("days");
  const open = new Set([...days.querySelectorAll("details[open]")].map(e=>e.dataset.time));
  days.replaceChildren();
  const daily = data.daily;
  daily.time.forEach((time,i)=>{
    const date = fmt.key(time*1000);
    if (date<today) return;
    const day = el("details",null,"daily"), summary = el("summary",null,"day");
    const text = el("span",sky(daily.weather_code[i]));
    text.append(el("small",amount(daily.precipitation_sum[i])));
    summary.append(el("strong",date===today?"Dnes":fmt.day(time*1000)),skyIcon(daily.weather_code[i]),text,
      el("strong",metric(daily.temperature_2m_min[i],"°")+" / "+metric(daily.temperature_2m_max[i],"°")));
    const wrap = el("div",null,"day-hours");
    day.dataset.time = String(time);
    day.append(summary,wrap);
    day.ontoggle = ()=>{
      if (!day.open || wrap.childElementCount) return;
      for (const h of hoursForDay(data,time)) {
        const row = el("div");
        row.append(el("strong",clock(h.t)),el("span",sky(h.code)),el("span",metric(h.temp,"°")),el("span",amount(h.rain)),el("span",speed(h.wind)));
        wrap.append(row);
      }
      if (!wrap.childElementCount) wrap.append(el("p","Pro tento den chybí hodinové údaje."));
    };
    day.open = open.has(String(time));
    days.append(day);
  });
  if (!days.childElementCount) days.append(el("p","Uložená předpověď již skončila."));
}

function render(forceStatus=false) {
  if (!record) return;
  const {data, stamp, actual} = record, now = Date.now(), c = data.current;
  const age = cacheAge(stamp,now), online = navigator.onLine, old = stale || !online || age>=3600000;
  const expired = age>=86400000 || Math.abs(c.time*1000-now)>7200000;
  fmt = formatters(data.timezone);
  const next = hourRows(data, now), today = fmt.key(now);
  const started = next.length>0 && next[0].t*1000<=now;
  // Within one snapshot the same endpoints identify the same ordered hourly rows.
  const unchanged = displayed?.record===record && displayed.today===today &&
    displayed.expired===expired && displayed.started===started &&
    rows[0]?.t===next[0]?.t && rows.at(-1)?.t===next.at(-1)?.t;
  if (unchanged && !forceStatus && displayed.old===old && displayed.online===online) return;
  displayed = {record,today,expired,started,old,online};
  message((failed?"Obnovení se nezdařilo. ":"")+(!online?"Offline. ":"")+(old?"Uložená předpověď. ":"")+
    providerName(actual)+(model!==actual?" · náhradní model":"")+" · "+fmt.day(stamp)+" "+fmt.clock(stamp),old);
  if (unchanged) return;
  rows = next;
  $("forecast").hidden = false;
  $("timezone").textContent = data.timezone;
  $("condition").textContent = expired ? "Aktuální údaje vypršely" : sky(c.weather_code)+" · "+clock(c.time);
  $("temp").textContent = expired?"—":metric(c.temperature_2m,"°");
  $("feels").textContent = expired?"—":metric(c.apparent_temperature," °C");
  $("wind").textContent = expired?"—":speed(c.wind_speed_10m);
  $("gust").textContent = !expired && c.wind_gusts_10m>=(c.wind_speed_10m ?? 0) && c.wind_gusts_10m<=500 ? speed(c.wind_gusts_10m) : "—";
  $("humidity").textContent = expired?"—":metric(c.relative_humidity_2m," %");
  document.querySelector(".hero").classList.toggle("night",!expired && c.is_day===0);
  document.querySelector(".hero-sky").replaceChildren(skyIcon(expired?null:c.weather_code,c.is_day===0));
  const wet = rainWindow(rows);
  const complete = rows.length===24 && started && rows.every((h,i)=>h.rain===0 && h.t===rows[0].t+3600*i);
  const later = wet && fmt.key(rows[wet.first].t*1000)!==today;
  $("outlook").textContent = wet ? (later?"Srážky zítra ":"Srážky ")+clock(rows[wet.first].t)+"–"+clock(wet.end)+" · "+amount(wet.total) :
    complete ? "Bez srážek do "+fmt.day((rows.at(-1).t+3600)*1000)+" "+clock(rows.at(-1).t+3600)+"." : "";
  drawHours();
  drawDays(data,today);
  drawSnow(data,now,expired);
}

async function json(url, signal) {
  const response = await fetch(url,{signal,credentials:"omit",referrerPolicy:"no-referrer",cache:"no-store"});
  if (!response.ok) throw Error("HTTP "+response.status);
  return response.json();
}
function favorites() {
  const active = saved.some(p=>samePlace(p,place));
  $("star").hidden = !savedCity(place);
  $("star").textContent = active?"★":"☆";
  $("star").setAttribute("aria-pressed",String(active));
  $("save").disabled = !saved.length && !savedCity(record?.place);
  $("favorites").replaceChildren(...saved.map(p=>button("★ "+p.name,()=>select(p))));
}
$("star").onclick = ()=>{
  if (saved.some(p=>samePlace(p,place))) saved = saved.filter(p=>!samePlace(p,place));
  else if (saved.length<20) saved.push(savedCity(place));
  else { message("Do oblíbených se vejde 20 míst.",true); return; }
  favorites();
};
function cancelLookup() {
  lookup?.abort();
  selection++;
  $("searchmsg").textContent = "";
  $("results").replaceChildren();
}
function picker(show) {
  cancelLookup();
  $("locations").hidden = !show;
  $("choose-place").setAttribute("aria-expanded",String(show));
  $("cancel").hidden = !place;
  $("locate").open = false;
  $("query").value = "";
  if (show) $("query").focus();
  else $("choose-place").focus({preventScroll:true});
}
$("choose-place").onclick = ()=>picker($("locations").hidden);
$("cancel").onclick = ()=>picker(false);
for (const p of presets) {
  const b = button(p.name,()=>select(p));
  b.dataset.preset = p.name;
  $("presets").append(b);
}
function select(p,snapshot=null) {
  // Reselecting a saved city is a refresh. Keep its forecast if the network is unavailable.
  if(!snapshot && canRefreshPlace(record,p)){
    picker(false);
    window.scrollTo({top:0});
    return load();
  }
  request?.abort();
  request = null;
  place = p;
  model = modelFor(p,snapshot?.preferred ?? model);
  record = snapshot;
  displayed = null;
  selectedTime = hourView = null;
  stale = !!snapshot;
  failed = false;
  $("hours").replaceChildren();
  $("days").replaceChildren();
  $("snow").open = false;
  $("depths").replaceChildren();
  $("place").textContent = p.name;
  $("choose-place").setAttribute("aria-label",p.name+" · Změnit místo");
  $("model").value = model;
  $("model").querySelector('[value="chmi"]').disabled = p.country!=="CZ";
  $("forecast").hidden = $("welcome").hidden = true;
  $("current").hidden = $("refresh").hidden = false;
  for (const id of ["temp","wind","gust","feels","humidity","condition"]) $(id).textContent="—";
  document.querySelector(".hero").classList.remove("night");
  document.querySelector(".hero-sky").replaceChildren();
  picker(false);
  radar.updatePin(p);
  favorites();
  window.scrollTo({top:0});
  if (snapshot) render();
  else load();
}
async function load() {
  if (!place) return;
  const p = place, preferred = model;
  request?.abort();
  const ctl = new AbortController();
  request = ctl;
  message("Načítám předpověď…");
  const fetchData = async actual=>{
    const attempt = new AbortController();
    const cancel = ()=>attempt.abort();
    ctl.signal.addEventListener("abort",cancel,{once:true});
    const timeout = setTimeout(cancel,actual==="chmi" ? 9000 : 16000);
    try {
      const data = await json(makeURL(p,actual),attempt.signal);
      if (!validateData(data)) throw Error("Invalid forecast");
      return data;
    } finally {
      clearTimeout(timeout);
      ctl.signal.removeEventListener("abort",cancel);
    }
  };
  try {
    let actual = preferred, data;
    try { data = await fetchData(actual); }
    catch (e) {
      if (preferred!=="chmi" || ctl.signal.aborted) throw e;
      actual = "best";
      data = await fetchData(actual);
    }
    if (request!==ctl) return;
    if (ctl.signal.aborted) throw Error("Timeout");
    record = {place:p,preferred,actual,stamp:Date.now(),data};
    stale = failed = false;
    favorites();
    render();
  } catch {
    if (request!==ctl) return;
    if (record) {
      model = record.preferred;
      $("model").value = model;
      stale = failed = true;
      render(true);
    } else {
      $("condition").textContent = "Předpověď není dostupná";
      message("Zkontroluj připojení a zkus obnovit předpověď nebo vyber jiné místo.",true);
    }
  } finally { if (request===ctl) request=null; }
}
$("refresh").onclick = load;
$("model").onchange = ()=>{ model=modelFor(place,$("model").value); load(); };
$("query").oninput = cancelLookup;
$("search").onsubmit = async ev=>{
  ev.preventDefault();
  cancelLookup();
  const q = $("query").value.trim(), id = selection;
  if (q.length<2) { $("searchmsg").textContent="Zadej alespoň dva znaky."; return; }
  const url = new URL("https://geocoding-api.open-meteo.com/v1/search");
  url.search = new URLSearchParams({name:q,count:6,language:"cs",format:"json"});
  $("searchmsg").textContent="Hledám…";
  const ctl = new AbortController();
  lookup = ctl;
  const timeout = setTimeout(()=>ctl.abort(),9000);
  try {
    const data = await json(url,ctl.signal);
    if (id!==selection) return;
    const found = (data.results??[]).map(r=>({
      name:r.name,lat:r.latitude,lon:r.longitude,country:r.country_code,region:r.admin1
    })).filter(validPlace);
    $("searchmsg").textContent = found.length?"Vyber místo":"Žádné výsledky.";
    for (const p of found) $("results").append(button([p.name,p.region,p.country].filter(Boolean).join(" · "),()=>select(p)));
  } catch { if (id===selection) $("searchmsg").textContent="Vyhledávání není dostupné."; }
  finally { clearTimeout(timeout); }
};
$("gps").onclick = ()=>{
  cancelLookup();
  const id = selection;
  if (!navigator.geolocation) { $("searchmsg").textContent="Poloha není v tomto prohlížeči dostupná."; return; }
  $("searchmsg").textContent="Zjišťuji polohu…";
  navigator.geolocation.getCurrentPosition(({coords})=>{
    if (id===selection) select({name:"Moje poloha",lat:+coords.latitude.toFixed(2),lon:+coords.longitude.toFixed(2),country:""});
  },()=>{
    if (id===selection) $("searchmsg").textContent="Polohu se nepodařilo získat. Zadej město ručně.";
  },{timeout:12000,maximumAge:600000,enableHighAccuracy:false});
};

$("save").onclick = ()=>{
  const snapshot = readSnapshot(record);
  const data = {version:1,favorites:saved,forecast:snapshot};
  const link = el("a");
  link.href = URL.createObjectURL(new Blob([JSON.stringify(data)],{type:"application/json"}));
  link.download = "rainreel.json";
  link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),30000);
};
function restore(data) {
  const snapshot = readSnapshot(data.forecast);
  const cities = Array.isArray(data.favorites) ? data.favorites.map(savedCity).filter(Boolean) : [];
  if (!snapshot && !cities.length) throw Error("No saved cities");
  for (const p of cities) if (saved.length<20 && !saved.some(c=>samePlace(c,p))) saved.push(p);
  $("filemsg").textContent = "Města jsou v této kartě. Nová data získáš výběrem města nebo obnovením.";
  if (snapshot) select(snapshot.place,snapshot);
  else { favorites(); picker(true); }
}
$("open").onchange = async ev=>{
  const file = ev.target.files[0], id = selection;
  if (!file) return;
  ev.target.value="";
  try {
    if (file.size>500000) throw Error("Oversized file");
    const data = JSON.parse(await file.text());
    if (id!==selection) return;
    if (data.version!==1) throw Error("Unknown version");
    restore(data);
  } catch { $("filemsg").textContent="Soubor nelze otevřít. Vyber soubor JSON z aplikace RainReel."; }
};
const prefix = "selia.weather.web.v1:";
$("legacy").onclick = ()=>{
  try {
    const read = key=>JSON.parse(localStorage.getItem(prefix+key));
    const favorites = read("favorites") ?? [];
    const last = savedCity(read("place"));
    if (last) favorites.unshift(last);
    restore({favorites,forecast:read("forecast")});
  } catch { $("filemsg").textContent="Žádná dostupná města. Starší polohu zařízení nepřebíráme."; }
};
$("erase").onclick = ()=>{
  request?.abort();
  request = record = place = selectedTime = hourView = displayed = fmt = null;
  model = "best";
  saved = [];
  rows = [];
  cancelLookup();
  $("query").value = "";
  $("choose-place").removeAttribute("aria-label");
  $("choose-place").removeAttribute("aria-expanded");
  $("locations").hidden = $("welcome").hidden = false;
  $("refresh").hidden = $("current").hidden = $("forecast").hidden = $("cancel").hidden = true;
  for (const id of ["place","condition","temp","feels","humidity","wind","gust","depths","hours","days","hour-detail","outlook","timezone"]) $(id).replaceChildren();
  document.querySelector(".hero").classList.remove("night");
  document.querySelector(".hero-sky").replaceChildren(skyIcon(2,false));
  favorites();
  radar.updatePin(null);
  message("");
  try {
    for (const key of ["place","model","favorites","forecast"]) localStorage.removeItem(prefix+key);
    $("filemsg").textContent="Místa smazána. Stažené soubory smaž zvlášť.";
  } catch { $("filemsg").textContent="Karta vyčištěna. Prohlížeč nepovolil smazání starších dat."; }
};
document.querySelector(".hero-sky").append(skyIcon(2,false));
addEventListener("offline",()=>render(true));
addEventListener("online",()=>{ stale=true; render(true); });
document.addEventListener("visibilitychange",()=>{ if (!document.hidden) render(); });
setInterval(()=>{ if (!document.hidden) render(); },60000);
if ("serviceWorker" in navigator) navigator.serviceWorker.register("./sw.js").catch(()=>{});
