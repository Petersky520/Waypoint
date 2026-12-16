import {VectorTile} from '@mapbox/vector-tile'
import Pbf from 'pbf'

// Render OpenMapTiles on a 2D canvas so the map also works in WebViews without WebGL.
const cache = new Map()
let template
async function fetchData(url, as) {
  const ctl = new AbortController()
  const timer = setTimeout(() => ctl.abort(), 12000)
  try {
    const res = await fetch(url, {signal:ctl.signal})
    if (!res.ok) throw Error(String(res.status))
    return await res[as]()
  } finally { clearTimeout(timer) }
}

async function source(z,x,y) {
  if (!template) template = fetchData('https://tiles.openfreemap.org/planet','json')
    .then(data => data.tiles[0]).catch(err => {template = null; throw err})
  const url = (await template).replace('{z}',z).replace('{x}',x).replace('{y}',y)
  if (!url.startsWith('https://tiles.openfreemap.org/')) throw Error('Unknown map source')
  if (!cache.has(url)) {
    if (cache.size >= 28) cache.delete(cache.keys().next().value)
    cache.set(url, fetchData(url, 'arrayBuffer').then(data => new VectorTile(new Pbf(data)))
      .catch(err => {cache.delete(url); throw err}))
  }
  return cache.get(url)
}

const greens = new Set(['grass','wood','forest','park','garden','pitch','playground','cemetery','meadow','recreation_ground'])
const weights = {motorway:10,trunk:9,primary:8,secondary:6,tertiary:5,minor:3.6,service:2,path:1.3,track:1.3,rail:1.4}
const types = {park:'#449c70',garden:'#449c70',museum:'#9573bf',attraction:'#9e71b9',railway:'#4887c4',university:'#5f80ad',hospital:'#d97976',shopping_mall:'#c48e53',theatre:'#9573bf',monument:'#9573bf',college:'#5f80ad',library:'#5f80ad'}

function paint(canvas, tile, z, scale, dx, dy) {
  const ctx = canvas.getContext('2d')
  ctx.scale(canvas.width/512, canvas.width/512)
  ctx.fillStyle = '#f1f3f4'
  ctx.fillRect(0,0,512,512)
  ctx.lineJoin = ctx.lineCap = 'round'
  const features = (name, draw) => {
    const layer = tile.layers[name]
    if (!layer) return
    const k = 512 * scale / layer.extent
    for (let i=0;i<layer.length;i++) {
      const f = layer.feature(i), p = f.properties
      let lines
      draw(p.class,p,() => lines ||= f.loadGeometry().map(line =>
        line.map(a => [a.x*k-dx, a.y*k-dy])))
    }
  }
  function path(lines, color, width) {
    ctx.beginPath()
    for (const row of lines) {
      ctx.moveTo(...row[0])
      for (let i=1;i<row.length;i++) ctx.lineTo(...row[i])
    }
    if (width) {
      ctx.strokeStyle = color
      ctx.lineWidth = width
      ctx.stroke()
    } else {
      ctx.fillStyle = color
      ctx.fill('evenodd')
    }
  }
  for (const name of ['landuse','landcover']) features(name,(cls,p,geometry) => {
    if (greens.has(cls)) path(geometry(), '#cbe8cf')
    else if (['school','college','university'].includes(cls)) path(geometry(),'#ece8f4')
    else if (cls === 'hospital') path(geometry(),'#f7e7e8')
    else if (cls === 'retail') path(geometry(),'#f5ede3')
  })
  features('water', (c,p,g) => path(g(),'#a8d9f3'))
  features('waterway', (c,p,g) => path(g(),'#a8d9f3',c==='river'?4:1.4))
  if (z>=15) features('building', (c,p,g) => path(g(),'#e4e8eb'))
  const roads = []
  features('transportation',(cls,p,g) => {
    const size = weights[cls]
    if (!size || (size < 3 && z<15) || (size<5 && z<13)) return
    const width = size * Math.min(4, Math.pow(1.47,z-15))
    const color = cls==='rail'?'#cbd1d6':size>=8?'#ffdb94':'#ffffff'
    roads.push({lines:g(),width,color,tunnel:p.brunnel==='tunnel'})
  })
  roads.sort((a,b)=>a.width-b.width)
  for (const {lines,width} of roads) if (width>=2.5) path(lines,'#dfe4e8',width+1.7)
  for (const {lines,width,color,tunnel} of roads) {
    if (tunnel) ctx.globalAlpha=.5
    path(lines,color,width)
    ctx.globalAlpha=1
  }

  const used = [], seen = new Set()
  function label(p,x,y,size,color,angle=0,dot=false) {
    const name = p['name:zh-Hans'] || p['name:zh'] || p.name
    if (!name || seen.has(name) || name.length>22 || x<0 || x>512 || y<0 || y>512) return
    ctx.font = (size>=14?'600 ':'500 ')+size+'px sans-serif'
    const half = ctx.measureText(name).width/2 + (dot?9:3)
    const w = Math.abs(Math.cos(angle))*half + Math.abs(Math.sin(angle))*size/2
    const h = Math.abs(Math.sin(angle))*half + Math.abs(Math.cos(angle))*size/2
    if (x-w<0 || x+w>512 || y-h<0 || y+h>512 ||
        used.some(b=>Math.abs(b.x-x)<b.w+w+12 && Math.abs(b.y-y)<b.h+h+12)) return
    used.push({x,y,w,h})
    seen.add(name)
    ctx.save()
    ctx.translate(x,y)
    ctx.rotate(angle)
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    ctx.strokeStyle = '#ffffffed'
    ctx.lineWidth = 3
    ctx.strokeText(name,dot?5:0,0)
    ctx.fillStyle = color
    ctx.fillText(name,dot?5:0,0)
    if (dot) {
      ctx.beginPath()
      ctx.arc(5-half,0,4.5,0,Math.PI*2)
      ctx.lineWidth=2
      ctx.stroke()
      ctx.fill()
    }
    ctx.restore()
  }
  features('place',(cls,p,g) => {
    if (['country','state','city','town','suburb','quarter','village','neighbourhood'].includes(cls) &&
        !(z>=14 && ['city','state'].includes(cls)) && (z>=16 || cls!=='neighbourhood'))
      label(p,...g()[0][0],cls==='neighbourhood'?12:16,'#536476')
  })
  if (z>=14) features('poi',(cls,p,g) => {
    if (types[cls] && p.name && p.name.length<=10) label(p,...g()[0][0],12,types[cls],0,true)
  })
  if (z>=12) features('transportation_name',(cls,p,g) => {
    if ((weights[cls] || 0)<(z>=16?3:5) || p.brunnel==='tunnel') return
    for (const line of g()) {
      const [x,y]=line[0], [a,b]=line[line.length-1]
      if (Math.hypot(a-x,b-y)<60) continue
      const angle = Math.atan((b-y)/(a-x))
      label(p,(x+a)/2,(y+b)/2,11,'#737f8b',angle)
    }
  })
  features('waterway',(cls,p,g)=>{
    if (cls==='river' && p.name) {
      const l=g()[0]
      label(p,...l[Math.floor(l.length/2)],14,'#4186b4',0)
    }
  })
}

const VectorLayer = L.GridLayer.extend({
  createTile(coords, done) {
    const canvas = document.createElement('canvas')
    canvas.width = canvas.height = 512 * Math.min(2,window.devicePixelRatio)
    const z = Math.min(14,coords.z-1), scale = 2**(coords.z-1-z)
    const x = Math.floor(coords.x/scale), y = Math.floor(coords.y/scale)
    source(z,x,y).then(tile=>{
      paint(canvas,tile,coords.z,scale,(coords.x%scale)*512,(coords.y%scale)*512)
      done(null,canvas)
    }).catch(err=>done(err,canvas))
    return canvas
  }
})
export function basemap(type) {
  if (type==='satellite') return L.tileLayer(
    'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
    {maxZoom:19,keepBuffer:1})
  if (type==='streets') return L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19})
  return new VectorLayer({tileSize:512,keepBuffer:1,maxZoom:19})
}

// Imagery contributors vary by coverage and zoom. Keep attribution with the active layer.
let attribution
export function imageryCredits(map, target) {
  const fallback='Vantor, Earthstar Geographics, GIS User Community'
  target.textContent=fallback
  let active=true, contributors
  function update() {
    if (!active || !contributors) return
    const bounds=map.getBounds(), z=map.getZoom()
    const providers=contributors.filter(c=>c.coverageAreas.some(a=>{
      if (z<a.zoomMin || z>a.zoomMax) return false
      const [south,west,north,east]=a.bbox
      return bounds.intersects([[south,west],[north,east]])
    })).map(c=>c.attribution)
    target.textContent=[...new Set(providers)].join(', ')||fallback
  }
  if(!attribution) attribution=fetchData('https://static.arcgis.com/attribution/World_Imagery','json')
    .then(data=>data.contributors).catch(()=>{attribution=null})
  attribution.then(data=>{contributors=data;update()})
  map.on('moveend',update)
  return ()=>{active=false;map.off('moveend',update)}
}
