"""Run with Python Playwright and Chromium. The app assets are served over loopback."""
import functools, http.server, pathlib, shutil, threading, os
from playwright.sync_api import sync_playwright

root = pathlib.Path(__file__).resolve().parents[1]
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=root/'app/src/main/assets')
server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), handler)
threading.Thread(target=server.serve_forever,daemon=True).start()
url = 'http://127.0.0.1:%d/' % server.server_port
shots = os.environ.get('SHOTS')

with sync_playwright() as p:
    browser=p.chromium.launch(executable_path=shutil.which('chromium'),args=['--no-sandbox'])
    page=browser.new_page(viewport={'width':390,'height':844},locale='zh-CN')
    errors=[]
    page.on('pageerror',lambda msg:errors.append(str(msg)))
    page.goto(url)
    page.wait_for_selector('#tutorial[data-step="1"]')
    page.click('#tutorialNext')
    page.wait_for_selector('#tutorial[data-step="2"]')
    page.click('#tutorialPrev')
    page.wait_for_selector('#tutorial[data-step="1"]')
    for step in (2, 3, 4):
        page.click('#tutorialNext')
        page.wait_for_selector(f'#tutorial[data-step="{step}"]')
    page.click('#tutorialNext')
    assert page.is_hidden('#overlay')
    assert page.evaluate("JSON.parse(localStorage.getItem('tutorialSeen'))") is True
    page.wait_for_selector('.pin')
    page.wait_for_timeout(2600)
    if shots: page.screenshot(path=shots+'/home.png')
    page.click('#route')
    page.mouse.click(186,212)
    page.mouse.click(246,179)
    assert page.locator('.node').count()==3
    assert page.locator('.leaflet-overlay-pane svg').bounding_box()['width'] >= 390
    page.click('#undo')
    assert page.locator('.node').count()==2
    page.mouse.click(205,155)
    page.click('#speedPresets [data-preset="run"]')
    assert page.input_value('#speed')=='12'
    assert page.input_value('#cadence')=='172'
    page.fill('#cadence','120')
    page.click('[data-delta="10"]')
    assert page.input_value('#cadence')=='130'
    page.click('#favorite')
    page.fill('#content input','外滩测试')
    page.click('#content button')
    page.click('#reset')
    page.click('#saved')
    page.click('#content .entry')
    assert page.locator('.node').count()==3
    assert page.text_content('#place')=='外滩测试'
    length=page.text_content('#length')
    for style in ['streets','satellite']:
        page.click('#layer')
        page.click(f'[data-layer="{style}"]')
        assert page.locator('.node').count()==3
        assert page.text_content('#length')==length
    assert page.is_visible('#imageryCredit') and not page.is_visible('#streetCredit')
    assert page.locator('#map img[src*="server.arcgisonline.com"]').count()>0
    assert page.evaluate("JSON.parse(localStorage.getItem('layer'))")=='satellite'
    if shots:
        page.wait_for_timeout(3200)
        page.screenshot(path=shots+'/route.png')
    page.click('#start')
    page.wait_for_timeout(1800)
    assert int(page.text_content('#steps'))>=2
    page.click('#pause')
    steps = page.text_content('#steps')
    page.wait_for_timeout(1200)
    assert page.text_content('#steps')==steps
    page.click('#pause')
    page.wait_for_timeout(1200)
    assert int(page.text_content('#steps'))>int(steps)
    if shots: page.screenshot(path=shots+'/live.png')
    page.click('#stop')
    page.click('#fixed')
    page.fill('#search input','-30.125, 122')
    page.press('#search input','Enter')
    assert page.input_value('#lat')=='-30.125000'
    page.fill('#lat','91')
    page.click('#start')
    assert page.is_hidden('#live')
    page.fill('#lat','31.2403')
    page.fill('#lon','121.486')
    page.fill('#cadence','0')
    page.click('#start')
    page.wait_for_timeout(1200)
    assert page.text_content('#steps')=='0'
    page.click('#stop')
    page.click('#help')
    page.click('#replayTutorial')
    page.wait_for_selector('#tutorial[data-step="1"]')
    page.click('#tutorialSkip')
    assert page.is_hidden('#overlay')
    page.click('#help')
    page.click('#content .entry')
    page.wait_for_selector('#content:has-text("Leaflet")')
    page.click('#close')
    for w,h in [(320,600),(360,720),(428,926),(1250,800)]:
        page.set_viewport_size({'width':w,'height':h})
        page.wait_for_timeout(230)
        assert page.evaluate('document.querySelector("#panel").scrollWidth <= document.querySelector("#panel").clientWidth')
        assert page.evaluate('document.querySelector("header").scrollWidth <= window.innerWidth')
    page.set_viewport_size({'width':390,'height':844})
    page.context.grant_permissions(['geolocation'], origin=url.rstrip('/'))
    page.context.set_geolocation({'latitude':31.2389,'longitude':121.4854,'accuracy':8})
    page.click('#locate')
    page.wait_for_selector('#place:has-text("本机位置")',timeout=3000)
    assert page.input_value('#lat')=='31.238900'
    assert page.input_value('#lon')=='121.485400'
    assert '本机位置' not in page.evaluate("localStorage.getItem('selection')") 
    page.click('#route')
    page.click('#reset')
    page.click('#locate')
    page.wait_for_selector('.node',timeout=3000)
    assert page.text_content('#length').startswith('1 个点')
    page.click('#fixed')
    page.click('#start')
    assert page.is_hidden('#locate')
    page.click('#stop')
    page.add_init_script('''window.Waypoint = {
        state:()=> '{}',locate:id=>window.ticket=id,command:(cmd,data)=>{window.sent=cmd;window.sentData=data},
        checkRoot:id=>{window.rootCheck=id;window.onRootStatus(id,true,'Root 权限可用')}
    }''')
    page.reload()
    assert page.is_hidden('#overlay')
    assert page.is_visible('#imageryCredit')
    page.click('#layer')
    assert page.get_attribute('[data-layer="satellite"]','aria-pressed')=='true'
    page.click('[data-layer="simple"]')
    assert not page.is_visible('#imageryCredit') and page.is_visible('#streetCredit')
    page.click('#apps')
    assert page.evaluate('window.sent')=='apps'
    page.click('#mode')
    page.click('#content .entry:has-text("本机应用")')
    assert not page.is_visible('#overlay')
    page.click('#locate')
    ticket=page.evaluate('window.ticket')
    page.click('#locate')
    before=page.input_value('#lat')
    page.evaluate('id=>window.onDeviceLocation(id,[10,20,25],"")',ticket)
    assert page.input_value('#lat')==before
    page.click('#locate')
    page.evaluate('window.onDeviceLocation(window.ticket,null,"denied")')
    page.click('#content button')
    assert page.evaluate('window.sent')=='appSettings'
    page.click('#importApk')
    page.click('#content .entry:has-text("导入 NewBlackbox 沙盒")')
    assert page.evaluate('window.sent')=='box'
    page.click('#importApk')
    page.click('#content .entry:has-text("交给系统安装")')
    assert page.evaluate('window.sent')=='import'
    page.click('#mode')
    page.click('#content .entry[data-mode="root"]')
    assert page.text_content('#mode span')=='Root 模式'
    assert page.evaluate('window.rootCheck')>=1
    page.click('#mode')
    page.click('#content .entry[data-mode="sandbox"]')
    assert page.text_content('#mode span')=='沙盒模式'
    page.click('#mode')
    page.click('#content .entry:has-text("管理 NewBlackbox 沙盒")')
    assert page.evaluate('window.sent')=='box'
    page.evaluate("""() => {
      window.sent = ''
      window.sentData = ''
      window.Waypoint.sandboxApps=()=>JSON.stringify([{pkg:'com.example.runner',label:'跑步测试'}])
      window.Waypoint.state=()=>JSON.stringify({
        plan:{points:[[31,121]],cadence:120,speed:5,sandbox:true},lat:31,lon:121,
        elapsed:1000,distance:0,length:0,steps:2,paused:false,arrived:false
      })
    }""")
    page.click('#launch')
    page.click('#content .entry[data-sandbox-app="com.example.runner"]')
    assert page.evaluate('window.sent')=='launchSandbox'
    assert page.evaluate('window.sentData')=='com.example.runner'
    page.click('#launch')
    page.click('#content button:has-text("打开 NewBlackbox 沙盒")')
    assert page.evaluate('window.sent')=='box'
    assert not errors,errors
    print('UI smoke tests passed')
    browser.close()
server.shutdown()
