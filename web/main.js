import {basemap,imageryCredits} from './basemap.js'
import {createElement,Box,ChevronDown,Star,CircleHelp,Search,X,MapPin,Route,Copy,MousePointerClick,Undo2,Trash2,Gauge,Minus,Plus,Footprints,Play,Square,Layers,LocateFixed,Smartphone,Terminal,Pause,Check,ArrowUpRight,PackagePlus,LoaderCircle,Satellite,LayoutGrid,Signpost,MapPinned,Nfc,Repeat,Infinity as InfinityIcon,Activity} from 'lucide'
const icons={Box,ChevronDown,Star,CircleHelp,Search,X,MapPin,Route,Copy,MousePointerClick,Undo2,Trash2,Gauge,Minus,Plus,Footprints,Play,Square,Layers,LocateFixed,Smartphone,Terminal,Pause,Check,ArrowUpRight,PackagePlus,LoaderCircle,Satellite,LayoutGrid,Signpost,MapPinned,Nfc,Repeat,InfinityIcon,Activity}
const $ = s => document.querySelector(s)
const icon = name => createElement(icons[name])
document.querySelectorAll('[data-icon]').forEach(el=>el.replaceWith(icon(el.dataset.icon)))
const native = window.Waypoint
const places = [
 ['上海外滩',31.240325,121.486039],['东方明珠广播电视塔',31.241531,121.49673],
 ['上海中心大厦',31.235651,121.501252],['上海人民广场',31.23045,121.4737],
 ['北京天安门',39.90872,116.39747],['杭州西湖',30.245,120.143],
 ['广州塔',23.1085,113.3191],['深圳市民中心',22.5431,114.0579]
]
const read = (key,def) => {
  try {return JSON.parse(localStorage.getItem(key)) ?? def} catch {return def}
}
const store = (key,value) => {
  try {localStorage.setItem(key,JSON.stringify(value))} catch {toast('本地存储空间不足，无法保存')}
}
let mode='sandbox', route=false, live=null, pending=false, rootCheckId=0
const isSandbox = () => mode==='sandbox'
const modeMeta={
  sandbox:{label:'沙盒模式',icon:'Box',scope:'沙盒模拟 · 支持 NewBlackbox 容器',detail:'在迹点内预演，或用 NewBlackbox 启动导入的测试应用。'},
  system:{label:'系统模式',icon:'Smartphone',scope:'模拟系统 GPS · 步频仅在迹点内生效',detail:'需要开发者授权，影响使用系统 GPS 的应用。步频仅供应用内测试。'},
  root:{label:'Root 模式',icon:'Terminal',scope:'Root 全局模拟 · GPS/网络/融合定位 · 停止后自动恢复',detail:'通过 Magisk / KernelSU / SukiSU 自动授予模拟定位并注入 GPS/网络/融合定位，无需手动配置开发者选项。'}
}
window.onRootStatus=(id,granted,message)=>{
  if(id!==rootCheckId) return
  toast(message||(granted?'Root 权限可用':'未检测到 Root 权限'))
}
let selection=read('selection',places[0]), path=read('path',[]), favorites=read('favorites',[])
let routeName=read('routeName',''), follow=true, marker, layer
const fmt = n => Number(n).toFixed(6)
const coords = p => p.map(fmt).join(', ')
const valid = p => p.length===2 && Math.abs(p[0])<=90 && Math.abs(p[1])<=180
const meters = m => m>=1000 ? (m/1000).toFixed(2)+' km' : Math.round(m)+' m'
const clock = ms => [Math.floor(ms/3600000), Math.floor(ms/60000)%60, Math.floor(ms/1000)%60]
  .map(n=>String(n).padStart(2,'0')).join(':')
const points = () => route ? path : [selection.slice(1)]
const latest = () => live ? [live.lat,live.lon] : points().slice(-1)[0] || selection.slice(1)
const distance = pts => pts.reduce((sum,p,i)=>i?sum+L.latLng(p).distanceTo(pts[i-1]):0,0)
const units={
  kmh:{label:'km/h',min:1,max:200,step:0.5,from:v=>v,to:v=>v},
  ms:{label:'m/s',min:0.28,max:55.56,step:0.2,from:v=>v/3.6,to:v=>Math.min(200,v*3.6)},
  pace:{label:'分/km',min:0.3,max:60,step:0.25,from:v=>60/v,to:v=>60/v}
}
const speedPresets={
  walk:{speed:5,cadence:110,label:'步行'},
  jog:{speed:9,cadence:155,label:'慢跑'},
  run:{speed:12,cadence:172,label:'跑步'},
  bike:{speed:20,cadence:0,label:'骑行'}
}
function syncPresets() {
  document.querySelectorAll('#speedPresets [data-preset]').forEach(btn=>{
    const preset=speedPresets[btn.dataset.preset]
    btn.setAttribute('aria-pressed',String(preset && Math.abs(speedKmh-preset.speed)<0.05))
  })
}
const validLoops=n=>Number.isInteger(n)&&n>=1&&n<=999
const validSpeed=n=>Number.isFinite(n)&&n>=1&&n<=200
let speedKmh=read('speedKmh',5), speedUnit=read('speedUnit','kmh')
let loops=read('loops',1), infinite=read('infinite',false)===true, jitter=read('jitter',true)!==false
if(!validSpeed(speedKmh)) speedKmh=5
if(!Object.keys(units).includes(speedUnit)) speedUnit='kmh'
if(!validLoops(loops)) loops=1
const speedField=$('#speed'), loopField=$('#loops')
loopField.value=loops
function showSpeed() {
  const unit=units[speedUnit]
  Object.assign(speedField,{min:unit.min,max:unit.max,step:unit.step})
  const value=unit.from(speedKmh).toFixed(2)
  speedField.value=speedUnit==='kmh'?+value:value
  $('#velocity small').textContent=unit.label
  $('#velocity label').textContent=speedUnit==='pace'?'每公里配速':'移动速度'
  document.querySelectorAll('#velocity [data-delta]').forEach((btn,i)=>btn.dataset.delta=i?unit.step:-unit.step)
  document.querySelectorAll('[data-unit]').forEach(btn=>btn.setAttribute('aria-pressed',btn.dataset.unit===speedUnit))
  syncPresets()
}
function paceText(kmh) {
  if(!kmh) return '—'
  const seconds=Math.round(3600/kmh)
  return Math.floor(seconds/60)+"'"+String(seconds%60).padStart(2,'0')+'"/km'
}
function closingLeg(pts,repeat) {
  if(!repeat||pts.length<2) return []
  const leg=[pts[pts.length-1],pts[0]]
  return distance(leg)>=0.5?leg:[]
}
function routeSummary() {
  const lap=distance(path)+distance(closingLeg(path,infinite||loops>1))
  const total=infinite?lap:lap*(validLoops(loops)?loops:1)
  $('#length').textContent=path.length+' 个点 · '+meters(total)
  $('#routeNote').textContent=path.length<2?'依次点击地图添加路线点，至少选择两个点':
    !infinite&&!validLoops(loops)?'请输入 1 到 999 的整数圈数':
    !validSpeed(speedKmh)?'请检查速度或配速':
    (infinite?'每圈约 ':loops>1?loops+' 圈预计 ':'预计用时 ')+clock(total*3600/speedKmh)+' · '+paceText(speedKmh)
}
function toggles() {
  $('#infiniteLoop').setAttribute('aria-pressed',infinite)
  document.querySelectorAll('#loopControl .stepper button,#loops').forEach(el=>el.disabled=infinite)
  $('#jitterToggle').setAttribute('aria-pressed',jitter)
  $('#jitterToggle').textContent=jitter?'已开启':'已关闭'
  $('#jitterControl small').textContent=route?'速度·步频·路线抖动':'步频抖动 · 位置固定'
}
function saveSettings() {
  if(validSpeed(speedKmh)) store('speedKmh',speedKmh)
  if(validLoops(loops)) store('loops',loops)
  store('speedUnit',speedUnit)
  store('infinite',infinite)
  store('jitter',jitter)
}
showSpeed()
let notice
function toast(s) {
  clearTimeout(notice)
  $('output').hidden=false
  $('output').textContent=s
  notice=setTimeout(()=>$('output').hidden=true,2800)
}

const map = L.map('map',{zoomControl:false,attributionControl:false,minZoom:3,maxZoom:19,
  doubleClickZoom:false,worldCopyJump:true,zoomAnimation:false}).setView(selection.slice(1),15)
const layers=[
  ['simple','简洁地图','浅色底图，突出路线和选点','MapPinned'],
  ['streets','标准街道图','查看街道、建筑与地名','Signpost'],
  ['satellite','卫星地图','查看卫星和航空影像','Satellite']
]
let currentLayer=read('layer','simple'), stopCredits
if(!layers.some(([id])=>id===currentLayer)) currentLayer='simple'
function loadLayer() {
  if(layer) map.removeLayer(layer)
  stopCredits?.()
  const satellite=currentLayer==='satellite'
  $('#retry').hidden=true
  $('#streetCredit').hidden=satellite
  $('#imageryCredit').hidden=!satellite
  document.querySelectorAll('#streetCredit a:not(:last-child)').forEach(a=>a.hidden=currentLayer==='streets')
  stopCredits=satellite?imageryCredits(map,$('#sources')):null
  $('#map').classList.toggle('imagery',satellite)
  $('#layer').classList.toggle('active',satellite)
  const next=basemap(currentLayer)
  layer=next
  next.on('tileerror',()=>{
    if(layer===next) $('#retry').hidden=false
  }).on('loading',()=>{if(layer===next) $('#retry').hidden=true}).addTo(map)
}
loadLayer()
$('#layer').onclick=()=>{
  const box=modal('选择底图')
  for(const [id,title,detail,symbol] of layers) {
    const option=entry(title,detail,symbol,()=>{
      close()
      if(id===currentLayer) return
      currentLayer=id
      store('layer',id)
      loadLayer()
    })
    option.dataset.layer=id
    option.setAttribute('aria-pressed',String(id===currentLayer))
    if(id===currentLayer) { option.classList.add('selected');option.append(icon('Check')) }
    box.append(option)
  }
}
$('#retry').onclick=loadLayer
const mobile=matchMedia('(max-width:720px)')
function layout() {
  const w=map.getSize().x, panel=live?$('#live'):$('#panel')
  const bottom=mobile.matches?panel.offsetHeight:0
  const left=mobile.matches?0:panel.offsetWidth+24
  const top=mobile.matches&&!live?58:0
  document.documentElement.style.setProperty('--bottom',bottom+'px')
  return {left,top,bottom,w}
}
function center(at=latest(),zoom=map.getZoom()) {
  const {left,top,bottom}=layout()
  const dest=map.project(at,zoom).subtract([left/2,(top-bottom)/2])
  map.setView(map.unproject(dest,zoom),zoom,{animate:false})
}
function fit() {
  const {left,top,bottom}=layout()
  if(points().length<2) return center()
  map.fitBounds(points(),{paddingTopLeft:[left+36,top+55],paddingBottomRight:[55,bottom+35],maxZoom:18,animate:false})
}
map.on('dragstart',()=>follow=false)
map.on('resize',()=>center())
$('#center').onclick=()=>{follow=true;center()}

let locationSequence=0, locating=0, browserWatch=null
const locate=$('#locate')
function locationButton() {
  locate.hidden=!!live
  locate.classList.toggle('busy',!!locating)
  locate.querySelector('svg').replaceWith(icon(locating?'LoaderCircle':'LocateFixed'))
  locate.querySelector('span').textContent=locating?'取消定位':route?'添加本机位置':'本机定位'
}
function cancelReading() {
  if(!locating) return
  locating=0
  if(native) native.locate(0)
  if(browserWatch!==null) navigator.geolocation.clearWatch(browserWatch)
  browserWatch=null
  locationButton()
}
function locationFailure(error) {
  const messages={
    denied:'没有位置权限。可在应用设置中允许使用期间访问位置，也可以继续手动选点。',
    disabled:'请打开手机的定位服务后重试。',
    unavailable:'当前没有可用的定位来源，请检查定位服务和权限。',
    mock:'只收到了模拟位置，请关闭其他模拟定位后重试。',
    timeout:'定位超时，请到信号较好的地方重试。'
  }
  const message=messages[error]||'暂时无法获取位置，请重试。'
  if(native && (error==='denied'||error==='disabled')) {
    const box=modal('无法获取本机位置')
    const p=document.createElement('p')
    p.textContent=message
    box.append(p,entry('打开设置',error==='denied'?'管理位置权限':'开启手机定位','Smartphone',()=>{
      close();native.command(error==='denied'?'appSettings':'locationSettings','')
    }))
  } else if(error!=='cancelled') toast(message)
}
window.onDeviceLocation=(id,result,error)=>{
  if(id!==locating||!locating) return
  cancelReading()
  if(live||pending) return
  if(error||!result) return locationFailure(error)
  const [lat,lon,accuracy]=result
  if(!valid([lat,lon])) return locationFailure('unavailable')
  const point=[+fmt(lat),+fmt(lon)]
  if(!choose(['本机位置',...point])) return
  center(point,accuracy>1000?12:accuracy>100?14:16)
  toast((route?'已添加路线点':'已获取本机位置')+' · 精度约 '+meters(Math.max(1,accuracy)))
}
locate.onclick=()=>{
  if(locating) return cancelReading()
  if(live||pending) return
  closeSearch()
  const id=++locationSequence
  locating=id
  locationButton()
  if(native) native.locate(id)
  else if(navigator.geolocation) {
    browserWatch=navigator.geolocation.watchPosition(
      ({coords:c})=>window.onDeviceLocation(id,[c.latitude,c.longitude,c.accuracy],''),
      e=>window.onDeviceLocation(id,null,['','denied','unavailable','timeout'][e.code]),
      {enableHighAccuracy:true,timeout:20000,maximumAge:0})
  } else window.onDeviceLocation(id,null,'unavailable')
}
$('#apps').onclick=()=>{
  if(!native) return toast('请在 Android 版迹点中查看本机应用')
  cancelReading()
  closeSearch()
  close()
  native.command('apps','')
}
$('#importApk').onclick=()=>{
  if(!native) return toast('请在 Android 版迹点中导入 APK')
  cancelReading()
  closeSearch()
  const panel=modal('导入 APK')
  panel.append(entry('导入 NewBlackbox 沙盒','在内置沙盒选择单个 APK，仅在容器内安装。','Box',openBox))
  panel.append(entry('交给系统安装','安装到当前手机用户资料，需在系统安装器中确认。','Smartphone',()=>{
    close()
    native.command('import','')
  }))
}
$('#in').onclick=()=>map.zoomIn()
$('#out').onclick=()=>map.zoomOut()
const markers=L.layerGroup().addTo(map)
const pin='<svg viewBox="0 0 42 51"><path fill="#008477" stroke="#fff" stroke-width="2.8" d="M21 49C19 48 2 33 2 21a19 19 0 1 1 38 0C40 33 23 48 21 49Z"/><circle fill="white" cx="21" cy="21" r="7.5"/></svg>'
function mark(p) {
  if(marker) {
    marker.forEach(m=>m.setLatLng(p))
    return
  }
  marker=[['halo','',[84,84],[42,42]],['pin',pin,[42,51],[21,50]]].map(([className,html,iconSize,iconAnchor])=>
    L.marker(p,{interactive:false,keyboard:false,zIndexOffset:1000,icon:L.divIcon({className,html,iconSize,iconAnchor})}).addTo(markers))
}
function draw() {
  markers.clearLayers()
  marker=null
  if(route) {
    const pts=live?live.plan.points:path
    L.polyline(pts,{interactive:false,weight:8,color:'white'}).addTo(markers)
    L.polyline(pts,{interactive:false,weight:5,color:'#008477'}).addTo(markers)
    const repeat=live?(live.infinite||live.loops>1):(infinite||loops>1)
    const closing=closingLeg(pts,repeat)
    if(closing.length) L.polyline(closing,{interactive:false,weight:4,color:'#008477',opacity:0.7,dashArray:'6 7'}).addTo(markers)
    pts.forEach((p,i)=>L.marker(p,{interactive:false,keyboard:false,
      icon:L.divIcon({className:'node',html:String(i+1),iconSize:[26,26]})}).addTo(markers))
  }
  if(!route||live) mark(latest())
}
function choose([name,lat,lon]) {
  if (live||pending||!valid([lat,lon])) return
  if(route) {
    if(path.length>=500) return toast('最多支持 500 个路线点')
    if(path.length && L.latLng(latest()).distanceTo([lat,lon])<.5) return toast('请与上一点间隔至少 0.5 米')
    path.push([lat,lon])
    routeName=''
  } else selection=[name,lat,lon]
  render()
  return true
}
map.on('click',e=>{
  if(!$('#results').hidden) return closeSearch()
  const p=e.latlng.wrap()
  choose(['自定义位置',+fmt(p.lat),+fmt(p.lng)])
})
function manual() {
  const a=$('#lat').value.trim(),b=$('#lon').value.trim(),p=[Number(a),Number(b)]
  if(!a||!b||!valid(p)) {toast('纬度应在 ±90° 内，经度应在 ±180° 内');return false}
  if(coords(p)!==coords(selection.slice(1))) {
    choose(['自定义位置',...p])
    center()
  }
  return true
}
for (const input of [$('#lat'),$('#lon')]) {
  input.onchange=manual
  input.onkeydown=e=>{if(e.key==='Enter') input.blur()}
}
function render() {
  cancelReading()
  locationButton()
  const current=modeMeta[mode]||modeMeta.sandbox
  $('#mode span').textContent=current.label
  $('#mode svg').replaceWith(icon(current.icon))
  $('#mode').classList.toggle('system',mode==='system')
  $('#mode').classList.toggle('root',mode==='root')
  $('#scope').textContent=current.scope
  $('#fixed').classList.toggle('active',!route)
  $('#route').classList.toggle('active',route)
  $('#fixedFields').hidden=route
  $('#routeFields').hidden=$('#velocity').hidden=$('#loopControl').hidden=$('#speedPresets').hidden=!route
  toggles()
  $('#place').textContent=route?(routeName||'路线规划'):selection[0]
  $('#lat').value=fmt(selection[1])
  $('#lon').value=fmt(selection[2])
  routeSummary()
  $('#undo').disabled=$('#reset').disabled=$('#copy').disabled=route&&!path.length
  $('#favorite').disabled=route&&path.length<2
  $('#favorite').classList.toggle('on',favoriteIndex()>=0)
  if(selection[0]!=='本机位置') store('selection',selection)
  store('path',path);store('routeName',routeName)
  draw()
  layout()
}
$('#fixed').onclick=()=>{route=false;render();center()}
$('#route').onclick=()=>{
  if(route) return
  route=true
  if(!path.length) path=[selection.slice(1)]
  render();fit()
}
$('#reset').onclick=()=>{path=[];routeName='';render()}
$('#undo').onclick=()=>{path.pop();routeName='';render()}
$('.controls').onclick=e=>{
  const btn=e.target.closest('[data-delta]')
  if(!btn) return
  const field=btn.parentElement.querySelector('input')
  const next=Math.min(+field.max,Math.max(+field.min,+field.value+Number(btn.dataset.delta)))
  field.value=field===speedField&&speedUnit!=='kmh'?next.toFixed(2):next
  field.dispatchEvent(new Event('input'))
}
speedField.oninput=()=>{
  const unit=units[speedUnit], value=+speedField.value
  speedKmh=value>=unit.min&&value<=unit.max?unit.to(value):NaN
  saveSettings();syncPresets();routeSummary()
}
$('#speedPresets').onclick=e=>{
  const btn=e.target.closest('[data-preset]')
  if(!btn) return
  const preset=speedPresets[btn.dataset.preset]
  if(!preset) return
  speedKmh=preset.speed
  $('#cadence').value=preset.cadence
  showSpeed();saveSettings();routeSummary()
}
$('#speedUnits').onclick=e=>{
  const unit=e.target.dataset.unit
  if(!unit||unit===speedUnit) return
  if(!validSpeed(speedKmh)) return toast('请先输入有效速度或配速')
  speedUnit=unit
  showSpeed();saveSettings();routeSummary()
}
loopField.oninput=()=>{
  loops=+loopField.value
  saveSettings();routeSummary();draw()
}
$('#infiniteLoop').onclick=()=>{
  infinite=!infinite
  if(!validLoops(loops)) loopField.value=loops=1
  toggles();saveSettings();routeSummary();draw()
}
$('#jitterToggle').onclick=()=>{
  jitter=!jitter
  toggles();saveSettings()
}
$('#copy').onclick=$('#liveCopy').onclick=async()=>{
  const data=coords(latest())
  try {
    if(native) native.copy(data)
    else await navigator.clipboard.writeText(data)
    toast('坐标已复制')
  } catch {toast(data)}
}

let request=0
const search=$('#search input')
function closeSearch() {
  request++
  search.value=''
  search.blur()
  $('#results').hidden=$('#clear').hidden=true
}
function entry(name,detail,symbol,action) {
  const btn=document.createElement('button')
  btn.type='button'
  btn.className='entry'
  const text=document.createElement('span'),small=document.createElement('small')
  text.textContent=name
  small.textContent=detail
  text.append(small)
  btn.append(icon(symbol),text)
  btn.onclick=action
  return btn
}
function results(items,title) {
  const box=$('#results')
  box.replaceChildren()
  box.hidden=$('#clear').hidden=false
  box.dataset.title=title
  items.forEach(item=>box.append(entry(item[0],coords(item.slice(1)),'MapPin',()=>{
    closeSearch();choose(item);center(latest(),16)
  })))
}
search.onfocus=()=>results(places.slice(0,5),'常用地点')
search.oninput=()=>{
  request++
  const items=places.filter(p=>p[0].includes(search.value.trim()))
  results(items,'输入地名或纬度, 经度后按搜索')
}
$('#clear').onclick=closeSearch
$('#search').onsubmit=e=>{
  e.preventDefault()
  const q=search.value.trim(),id=++request
  const fields=q.split(/[，,\s]+/)
  if(fields.length===2 && fields.every(x=>x!==''&&Number.isFinite(+x))) {
    const p=fields.map(Number)
    if(!valid(p)) return toast('经纬度超出范围')
    closeSearch();choose(['自定义位置',...p]);center(latest(),16);return
  }
  const local=places.filter(p=>p[0].includes(q))
  if(local.length||!native) return results(local,local.length?'搜索结果':'网页版仅支持常用地点和坐标')
  results([],'正在通过 Android 搜索地点…')
  native.search(q,id)
  setTimeout(()=>{if(request===id) results([],'搜索超时，可直接输入坐标')},10000)
}
window.onPlaces=(id,items)=>{
  if(request!==id) return
  request++
  results(items,items.length?'搜索结果':'未找到地点或系统地理编码不可用，请输入坐标')
}

let onClose=null
function modal(title,html='') {
  onClose=null
  cancelReading()
  closeSearch()
  $('#title').textContent=title
  $('#content').innerHTML=html
  $('#overlay').hidden=false
  return $('#content')
}
function close(){
  $('#overlay').hidden=true
  if(onClose) {const fn=onClose;onClose=null;fn()}
}
$('#overlay').onclick=e=>{if(e.target===$('#overlay')) close()}
$('#close').onclick=close
document.onkeydown=e=>{if(e.key==='Escape'){close();closeSearch()}}
function favoriteIndex() {
  return favorites.findIndex(f=>f.route===route && JSON.stringify(f.points)===JSON.stringify(points()))
}
$('#favorite').onclick=()=>{
  if(!route&&!manual()) return
  const index=favoriteIndex()
  if(index>=0) {
    favorites.splice(index,1);store('favorites',favorites);render();toast('已取消收藏');return
  }
  modal(route?'收藏路线':'收藏地点','<input maxlength="40" aria-label="收藏名称"><button class="primary">保存收藏</button>')
  const field=$('#content input')
  field.value=route?(routeName||'路线 '+(favorites.length+1)):selection[0]
  $('#content button').onclick=()=>{
    const name=field.value.trim()
    if(!name) return toast('请输入收藏名称')
    favorites.unshift({name,route,points:[...points()],speed:speedKmh,speedUnit,loops,infinite,jitter,cadence:$('#cadence').value})
    if(route) routeName=name
    else selection[0]=name
    store('favorites',favorites);close();render();toast('已收藏')
  }
}
$('#saved').onclick=()=>{
  if(live||pending) return toast('请先停止当前模拟')
  const list=modal('我的收藏',favorites.length?'':'<p>点击地点或路线旁的星标，即可保存到这里。</p>')
  favorites.forEach((f,i)=>{
    const row=document.createElement('div'),del=document.createElement('button')
    row.className='row'
    del.setAttribute('aria-label','移除收藏')
    del.append(icon('Trash2'))
    del.onclick=()=>{favorites.splice(i,1);store('favorites',favorites);render();$('#saved').click()}
    row.append(entry(f.name,f.route?f.points.length+' 个点 · '+meters(distance(f.points)):coords(f.points[0]),f.route?'Route':'MapPin',()=>{
      route=f.route
      if(route) {path=[...f.points];routeName=f.name}
      else selection=[f.name,...f.points[0]]
      speedKmh=validSpeed(+f.speed)?+f.speed:5
      speedUnit=Object.keys(units).includes(f.speedUnit)?f.speedUnit:'kmh'
      loopField.value=loops=validLoops(f.loops)?f.loops:1
      infinite=f.infinite===true
      jitter=f.jitter??true
      $('#cadence').value=f.cadence
      showSpeed();saveSettings()
      close();render();fit()
    }),del)
    list.append(row)
  })
}
const tutorialSteps=[
  {
    icon:'Box',
    heading:'选择适合你的模拟模式',
    items:[
      ['沙盒模式（推荐）','无需 Root 或开发者选项，直接把应用导入内置 NewBlackbox 沙盒运行，独立同步定位、步频与 NFC，不影响手机原应用。'],
      ['Root 模式','已 Root 手机（Magisk / KernelSU / SukiSU）可一键自动授权并注入 GPS、网络与融合定位，无需手动配置开发者选项，停止后自动恢复。'],
      ['系统模式','未 Root 时可在「开发者选项 → 选择模拟位置信息应用」中勾选迹点，对系统 GPS 应用生效。']
    ]
  },
  {
    icon:'Route',
    heading:'选点定位与拟真跑步路线',
    items:[
      ['定点模拟','点击地图、搜索地名/经纬度，或点左下角「本机定位」快速填入坐标。'],
      ['路线与循环','切换「路线模拟」后依次点地图画线，可设置循环次数或开启「无限循环」，多圈自动平滑回起点不瞬移。'],
      ['单位与拟真跑步','支持 km/h、m/s、分/km 切换；默认开启「拟真跑步」，速度、步频与路线会像真人跑步一样自然波动。']
    ]
  },
  {
    icon:'Smartphone',
    heading:'沙盒导入、权限授权与 NFC',
    items:[
      ['导入应用','点击「开始模拟 → 启动沙盒测试应用 → 打开 NewBlackbox 沙盒」，可按应用名称从本机导入或选择单个 APK。'],
      ['关键权限','在沙盒页可一键申请「运动权限」（计步）与「相机权限」（拍照/人脸识别）；指纹与生物识别已自动支持。'],
      ['NFC 模拟','支持贴近读取实体 NFC 标签或输入链接，直接向沙盒内应用触发模拟 NFC 跳转。']
    ]
  },
  {
    icon:'Play',
    heading:'实时控制与常用技巧',
    items:[
      ['模拟控制','运行中可查看当前圈数、实时速度/配速、步频与里程，并随时暂停、继续或停止模拟。'],
      ['收藏与图层','点星标可收藏常用地点或路线（连同速度单位和循环设置）；点右上角图层按钮可切换简洁图、街道图或卫星图。'],
      ['随时回看','之后需要查看操作说明时，点击顶部「使用指南」即可重新打开本教程。']
    ]
  }
]
function tutorial(index=0) {
  const step=tutorialSteps[index]
  const total=tutorialSteps.length
  const last=index===total-1
  const box=modal('新手教程')
  onClose=()=>store('tutorialSeen',true)
  const wrap=document.createElement('div')
  wrap.id='tutorial'
  wrap.dataset.step=String(index+1)
  const top=document.createElement('div')
  top.className='tutorial-top'
  const dots=document.createElement('div')
  dots.className='tutorial-dots'
  tutorialSteps.forEach((_,i)=>{
    const dot=document.createElement('span')
    if(i===index) dot.className='active'
    dots.append(dot)
  })
  const counter=document.createElement('span')
  counter.className='tutorial-step'
  counter.textContent=(index+1)+' / '+total
  top.append(dots,counter)
  if(!last && index>0) {
    const skip=document.createElement('button')
    skip.type='button'
    skip.id='tutorialSkip'
    skip.className='tutorial-skip'
    skip.textContent='跳过'
    skip.onclick=close
    top.append(skip)
  }
  const hero=document.createElement('div')
  hero.className='tutorial-hero'
  const badge=document.createElement('span')
  badge.className='tutorial-badge'
  badge.append(icon(step.icon))
  const heading=document.createElement('h3')
  heading.textContent=step.heading
  hero.append(badge,heading)
  const list=document.createElement('ul')
  list.className='tutorial-list'
  for(const [lead,detail] of step.items) {
    const li=document.createElement('li')
    const strong=document.createElement('b')
    strong.textContent=lead+'：'
    li.append(strong,document.createTextNode(detail))
    list.append(li)
  }
  const actions=document.createElement('div')
  actions.className='tutorial-actions'
  const left=document.createElement('button')
  left.type='button'
  left.className='tutorial-secondary'
  if(index===0) {
    left.id='tutorialSkip'
    left.textContent='跳过教程'
    left.onclick=close
  } else {
    left.id='tutorialPrev'
    left.textContent='上一步'
    left.onclick=()=>tutorial(index-1)
  }
  const next=document.createElement('button')
  next.type='button'
  next.id='tutorialNext'
  next.className='primary'
  next.textContent=last?'开始使用':'下一步'
  next.onclick=()=>last?close():tutorial(index+1)
  actions.append(left,next)
  wrap.append(top,hero,list,actions)
  box.append(wrap)
}
function guidance() {
  const box=modal('使用指南','<button type="button" id="replayTutorial" class="tutorial-replay">重新查看新手教程</button><p><b>地图图层</b><br>点击地图右上角的图层按钮，可切换简洁地图、标准街道图和卫星地图。卫星影像来自 Esri，并非实时画面。</p><p><b>本机应用</b><br>点击顶部四格图标查看当前用户资料中的应用。列表仅在手机上读取。普通启动不会授予沙盒数据，支持的应用需要你确认才会接收本次模拟。</p><p><b>本机定位</b><br>点击地图左下方按钮，允许使用期间访问位置。定点模式会填入当前坐标，路线模式会追加一个点。定位只读取一次，再次点击可取消。模拟期间请先停止模拟。</p><p><b>导入 APK</b><br>点击顶部的安装包图标，选择「导入 NewBlackbox 沙盒」或「交给系统安装」。</p><p><b>定点与路线</b><br>点击地图或搜索纬度、经度。切换路线后依次添加途经点，可选 km/h、m/s 或分/km（小数分钟）。设置循环次数或开启无限循环，多圈路线会从末点连回起点。拟真跑步会让速度、步频和路线轻微抖动，定点时只改变步频。步频设为 0 可关闭计步，暂停和到达后停止计步。</p><p><b>沙盒模式</b><br>沙盒和测试表已内置。开始模拟后点「启动沙盒测试应用 → 打开 NewBlackbox 沙盒」，在容器内导入并启动可信测试包。仅影响容器内的兼容副本，不改系统计步。</p><p><b>NFC 模拟</b><br>在模式菜单或「启动沙盒测试应用」中打开「NFC 模拟」，可贴近读取实体 NFC 标签或手动输入链接，直接向 NewBlackbox 沙盒内应用发送模拟 NFC Intent（不发射射频信号）。</p><p><b>Root 模式</b><br>适用于已获取 Root 权限的设备（Magisk / KernelSU / SukiSU）。启动模拟时自动通过 Root 授予模拟位置权限并同步注入 GPS、网络与融合定位，无需手动在开发者选项中设置；停止模拟后自动恢复系统模拟位置授权。</p><p><b>系统模式</b><br>连续点击系统版本号 7 次启用开发者选项，找到「选择模拟位置信息应用」，选择迹点，并打开手机定位。仅在授权测试设备使用，结束后点击停止。</p><p>收藏保存在本机。在线地图请求会包含浏览区域，地名搜索使用系统地理编码服务。</p>')
  $('#replayTutorial').onclick=()=>tutorial(0)
  if(native) {
    box.append(entry('手机隔离空间','前往系统安全设置，查找私密空间','Box',()=>native.command('security','')))
    box.append(entry('开发者选项','前往设置模拟位置应用','Smartphone',()=>native.command('settings','')))
  }
  box.append(entry('开源许可','Leaflet、Lucide 与地图解析库','Check',async()=>{
    const panel=modal('开源许可')
    const pre=document.createElement('div')
    pre.style.whiteSpace='pre-wrap';pre.style.overflowWrap='anywhere'
    panel.replaceChildren(pre)
    pre.textContent=await (await fetch('vendor/libs.LICENSE')).text()
  }))
}
$('#help').onclick=guidance
function openBox() {
  if(!native) return toast('请在 Android 版迹点中打开沙盒')
  close()
  native.command('box','')
}
function openNfc() {
  if(!native) return toast('请在 Android 版迹点中使用 NFC 模拟')
  close()
  native.command('nfc','')
}
$('#mode').onclick=()=>{
  if(live||pending) return toast('请先停止当前模拟')
  const box=modal('模拟模式')
  for(const id of ['sandbox','root','system']) {
    const meta=modeMeta[id]
    const btn=entry(meta.label,meta.detail,meta.icon,()=>{
      if(id!=='sandbox'&&!native) return toast('请在 Android 版迹点中使用'+meta.label)
      mode=id;close();render()
      if(id==='root'&&native?.checkRoot) native.checkRoot(++rootCheckId)
    })
    btn.dataset.mode=id
    btn.classList.add('tone-'+id)
    if(mode===id) {btn.classList.add('selected');btn.append(icon('Check'))}
    box.append(btn)
  }
  const boxEntry=entry('管理 NewBlackbox 沙盒','导入和管理测试应用，或试用内置测试表','PackagePlus',openBox)
  boxEntry.classList.add('tone-sandbox')
  const nfcEntry=entry('NFC 模拟','读取实体标签或发送模拟 NFC 跳转到沙盒应用','Nfc',openNfc)
  nfcEntry.classList.add('tone-nfc')
  box.append(boxEntry,nfcEntry)
  box.append(entry('本机应用','浏览当前空间的系统应用和已安装应用','LayoutGrid',()=>$('#apps').click()))
  box.append(entry('新手使用教程','分步了解模拟定位、路线跑步与沙盒使用','CircleHelp',()=>tutorial(0)))
  box.append(entry('隔离与授权说明','查看操作步骤','CircleHelp',guidance))
}
$('#launch').onclick=()=>{
  if(!native) return toast('请在 Android 版迹点中启动测试应用')
  const panel=modal('启动沙盒测试应用','<p>选择已导入的沙盒应用直接同步本次模拟并启动，或打开沙盒管理与导入新应用。</p><button class="primary">打开 NewBlackbox 沙盒</button>')
  $('#content button').onclick=openBox
  let apps=[]
  try { apps=native.sandboxApps?JSON.parse(native.sandboxApps()||'[]'):[] } catch {}
  for(const app of apps) {
    const item=entry(app.label,'同步本次模拟定位与步频并启动 · '+app.pkg,'Play',()=>{
      close()
      native.command('launchSandbox',app.pkg)
      toast('正在同步模拟并启动 '+app.label)
    })
    item.dataset.sandboxApp=app.pkg
    item.classList.add('tone-play')
    panel.append(item)
  }
  const nfcLaunch=entry('NFC 模拟跳转','同步当前模拟并向沙盒内应用发送 NFC 标签或链接','Nfc',openNfc)
  nfcLaunch.classList.add('tone-nfc')
  panel.append(nfcLaunch)
  panel.append(entry('兼容应用接口','直接选择支持迹点接口的应用，例如迹点接收器。','Smartphone',()=>{close();native.command('launch','')}))
  $('#content').append(entry('本机应用','按名称或包名搜索，筛选系统自带或支持沙盒的应用','LayoutGrid',()=>$('#apps').click()))
  $('#content').append(entry('导入 APK','选择导入到容器或交给系统安装','PackagePlus',()=>{
    close();$('#importApk').click()
  }))
}

function showState(s) {
  if(s.pending) return
  pending=false
  $('#start').disabled=false
  if(!s.plan) {
    if(live) {
      live=null
      $('#panel').hidden=$('#search').hidden=false
      $('#live').hidden=true
      render();fit()
    }
    if(s.error) toast(s.error)
    return
  }
  const first=!live
  live=s
  if(first) {
    mode=s.mode||s.plan.mode||(s.plan.root?'root':s.plan.sandbox?'sandbox':'system')
    if(!modeMeta[mode]) mode='sandbox'
    route=s.plan.points.length>1
    if(route) path=s.plan.points
    else if(coords(selection.slice(1))!==coords(s.plan.points[0])) selection=['自定义位置',...s.plan.points[0]]
    if(route) {
      speedKmh=s.plan.speed
      if(Object.keys(units).includes(s.plan.speedUnit)) speedUnit=s.plan.speedUnit
      showSpeed()
    }
    $('#cadence').value=s.plan.cadence
    $('#panel').hidden=$('#search').hidden=true
    $('#live').hidden=false
    $('#launch').hidden=!isSandbox()
    $('#liveSpeed').hidden=$('#traveled').hidden=$('#progress').hidden=!route
    follow=true
    render()
  }
  const ended=s.arrived||s.paused
  const title=!route?'定点模拟中':s.infinite?'路线循环中 · 第 '+s.lap+' 圈':
    s.loops>1?'路线模拟中 · 第 '+s.lap+'/'+s.loops+' 圈':'路线模拟中'
  $('#liveTitle').textContent=s.arrived?'已到达 · 保持终点':s.paused?'模拟已暂停':title
  $('#dot').style.background=ended?'#e6a03e':''
  $('#coords').textContent=coords(latest())+'  ·  WGS-84'
  $('#time').textContent=clock(s.elapsed)
  $('#steps').textContent=s.steps
  $('#rate').textContent=ended?0:(s.cadence??s.plan.cadence)
  const kmh=ended?0:(s.speedMps??s.plan.speed/3.6)*3.6
  const unit=units[speedUnit]
  $('#liveSpeed').textContent=speedUnit==='pace'?'实时配速 '+paceText(kmh):
    '实时速度 '+unit.from(kmh).toFixed(2)+' '+unit.label
  $('#traveled b').textContent=meters(s.distance)
  const length=s.infinite?s.lapLength:s.length
  $('#progress').value=length>0?Math.min(1,(s.infinite?s.lapDistance:s.distance)/length):0
  $('#pause').hidden=s.arrived
  $('#pause').replaceChildren(icon(s.paused?'Play':'Pause'),s.paused?'继续':'暂停')
  mark(latest())
  layout()
  if(first || (follow&&route&&!s.paused)) center()
}
let previous=''
function sync() {
  if(!native) return
  const state=native.state()
  if(state!==previous) {
    previous=state
    showState(JSON.parse(state))
  }
}
$('#start').onclick=()=>{
  if(live||pending||(!route&&!manual())) return
  if(route&&path.length<2) return toast('请至少选择两个路线点')
  const cadence=+$('#cadence').value
  if(route&&!validSpeed(speedKmh)) return toast('请输入 '+speedField.min+' 至 '+speedField.max+' '+units[speedUnit].label)
  if(route&&!infinite&&!validLoops(loops)) return toast('请输入 1 到 999 的整数圈数')
  if(!$('#cadence').value||!Number.isInteger(cadence)||cadence<0||cadence>300) return toast('请输入 0 到 300 的整数步频')
  if(mode==='system'&&!native.allowed()) return guidance()
  closeSearch()
  cancelReading()
  const plan={points:points(),sandbox:isSandbox(),root:mode==='root',mode,speed:validSpeed(speedKmh)?speedKmh:5,speedUnit,cadence,
    loops:route&&!infinite?loops:1,infinite:route&&infinite,jitter}
  if(native) {
    pending=true;previous=''
    $('#start').disabled=true
    native.command('start',JSON.stringify(plan))
  } else preview(plan)
}
$('#stop').onclick=()=>{
  if(native) native.command('stop','')
  else {clearInterval(timer);showState({})}
}
$('#pause').onclick=()=>{
  if(native) native.command('pause','')
  else {
    if(live.paused) origin=performance.now()-live.elapsed
    live.paused=!live.paused
    showState(live)
  }
}

// Browser-only preview. Android always uses the native monotonic clock and Track.
let timer,origin
const clamp=(x,min,max)=>Math.max(min,Math.min(x,max))
function drift(value,dt,tau,sigma,limit,change) {
  const decay=Math.exp(-dt/tau)
  const normal=Math.sqrt(-2*Math.log(1-Math.random()))*Math.cos(2*Math.PI*Math.random())
  const next=value*decay+normal*sigma*Math.sqrt(1-decay*decay)
  return clamp(value+clamp(next-value,-change,change),-limit,limit)
}
const rad=Math.PI/180
function heading([lat,lon],[a,b]) {
  const delta=(b-lon)*rad
  return Math.atan2(Math.sin(delta)*Math.cos(a*rad),
    Math.cos(lat*rad)*Math.sin(a*rad)-Math.sin(lat*rad)*Math.cos(a*rad)*Math.cos(delta))
}
function travel([lat,lon],meters,angle) {
  const d=meters/6371000, y=lat*rad
  const dest=Math.asin(clamp(Math.sin(y)*Math.cos(d)+Math.cos(y)*Math.sin(d)*Math.cos(angle),-1,1))
  const dx=Math.atan2(Math.sin(angle)*Math.sin(d)*Math.cos(y),Math.cos(d)-Math.sin(y)*Math.sin(dest))
  return [dest/rad,(lon+dx/rad+540)%360-180]
}
function preview(plan) {
  const {points,loops,infinite,jitter}=plan, repeat=infinite||loops>1
  const pts=points.concat(closingLeg(points,repeat).slice(1))
  const lapLength=distance(pts), length=infinite?lapLength:lapLength*loops
  const base=lapLength?plan.speed/3.6:0, last=pts.length-1
  const legs=pts.slice(1).map((to,i)=>({from:pts[i],to,len:distance([pts[i],to]),angle:heading(pts[i],to)}))
  function turn(i) {
    if(!repeat&&(i===0||i===last)) return 0
    const incoming=heading(pts[i],pts[i?i-1:last-1])+Math.PI
    return (1-Math.cos(incoming-legs[i%last].angle))/2
  }
  let elapsed=0, traveled=0, steps=0, speed=base, cadence=plan.cadence
  let paceNoise=0,strideNoise=0,lateral=0,along=0
  let lapDistance=0,remaining=0,i=0,arrived=false
  origin=performance.now()
  function advance(dt) {
    if(jitter&&base) {
      const radius=Math.min(12,base*2)
      const corner=Math.max(0,turn(i)*(1-remaining/radius),turn(i+1)*(1-(legs[i].len-remaining)/radius))
      paceNoise=drift(paceNoise,dt,9,.045,.095,.035*dt)
      const t=elapsed+dt, warmup=.84+.16*Math.min(1,t/3)
      const ratio=(1+paceNoise+.023*Math.sin(t*Math.PI/6))*warmup*(1-.15*corner)
      speed=clamp(base*ratio,Math.max(.25,base*.72),Math.min(55.55,base*1.15))
      lateral=drift(lateral,dt,8,1.7,4,.85*dt)
      along=drift(along,dt,4,.22,.4,speed*dt*.35)
    }
    if(jitter&&plan.cadence) {
      strideNoise=drift(strideNoise,dt,6,5,10,3*dt)
      const bound=Math.min(12,plan.cadence*.1)
      const change=clamp((base?speed/base-1:0)*.45*plan.cadence+strideNoise,-bound,bound)
      cadence=Math.round(clamp(plan.cadence+change,1,300))
    }
    if(base&&!infinite&&traveled+dt*speed>=length) {
      dt=(length-traveled)/speed
      arrived=true
    }
    elapsed+=dt
    steps+=cadence*dt/60
    traveled=arrived?length:traveled+dt*speed
    lapDistance=arrived?lapLength:lapLength?traveled%lapLength:0
    remaining=lapDistance
    i=0
    while(i<last-1&&remaining>=legs[i].len) remaining-=legs[i++].len
  }
  function frame() {
    if(live?.paused||arrived) return
    const target=(performance.now()-origin)/1000
    while(elapsed<target&&!arrived) advance(Math.min(1,target-elapsed))
    let pos=pts[last]
    if(base&&!arrived) {
      const {from,to,len,angle}=legs[i]
      const taper=Math.min(1,remaining/6,(len-remaining)/6)
      pos=travel(from,remaining+along*taper,angle)
      if(lateral) pos=travel(pos,lateral*taper,heading(pos,to)+Math.PI/2)
    }
    const lap=arrived?loops:lapLength?1+Math.floor(traveled/lapLength):1
    showState({plan,lat:pos[0],lon:pos[1],length,distance:traveled,arrived,loops,infinite,lap,lapDistance,lapLength,
      speedMps:arrived?0:speed,cadence:arrived?0:cadence,elapsed:elapsed*1000,steps:Math.floor(steps)})
  }
  frame();timer=setInterval(frame,400)
}
render()
center()
if(native) {sync();setInterval(sync,500)}
if(!read('tutorialSeen',false) && !live) tutorial(0)
