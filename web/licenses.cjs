const fs=require('fs')
const paths=['../app/src/main/assets/vendor/leaflet.LICENSE','lucide/LICENSE','@mapbox/vector-tile/LICENSE.txt','@mapbox/point-geometry/LICENSE','pbf/LICENSE']
fs.writeFileSync('../app/src/main/assets/vendor/libs.LICENSE',paths.map(p=>p.split('/').slice(-2).join('/')+'\n'+fs.readFileSync(p.startsWith('.')?p:'node_modules/'+p,'utf8')).join('\n\n'))
