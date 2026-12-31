// Compiles the glass globe's shaders (ui/discover/GlassGlobeShaders.kt) and
// draws the app's own mesh with them, the way GlassPainter does.
//
//   GLOBE_MESH_OUT=/tmp/mesh ./gradlew :app:testDebugUnitTest --tests '*GlobeMeshTest*'
//   node tools/globe_shader/check.js /tmp/mesh /tmp/globe.png
//
// Needs Playwright and its Chromium, whose WebGL 2 is OpenGL ES 3. A pass here
// is not a phone compiling them: drivers differ.
const { chromium } = require('playwright')
const fs = require('fs')
const path = require('path')
const [mesh, out] = process.argv.slice(2)
const root = path.join(__dirname, '../../app/src/main')
const kt = fs.readFileSync(path.join(root, 'java/tf/monochrome/android/ui/discover/GlassGlobeShaders.kt'), 'utf8')
const parts = {}
for (const [, name, head, body] of kt.matchAll(/const val (\w+) = ((?:\w+ \+ )*)"""([\s\S]*?)"""/g))
  parts[name] = head.split(' + ').filter(Boolean).map(h => parts[h]).join('') + body
const bin = n => fs.readFileSync(path.join(mesh, n + '.bin')).toString('base64')
const data = { parts, land: bin('land'), walls: bin('walls'), coast: bin('coast'), borders: bin('borders'), cities: bin('cities'), glow: bin('glow'),
  rings: JSON.parse(fs.readFileSync(path.join(root, 'assets/world_radio.json'))).land }
const fx = { land: .3, lit: .55, glow: .3, width: 3.5, blur: .5 }
const dark = { acc: [1, .31, .6], base: [.05, .045, .07], ink: [1, 1, 1], light: 0 }
const light = { acc: [.68, .12, .36], base: [.98, .96, .98], ink: [.11, .1, .12], light: 1 }
const at = (lat, lon, zoom, page, f) => ({ yaw: -lon * Math.PI / 180, pitch: lat * Math.PI / 180, zoom, ...page, fx: { ...fx, ...f } })
const scenes = [at(20, 15, 1, dark), at(30, 140, 2.2, dark), at(47, 10, 9, dark), at(52, 5, 48, dark), at(20, 15, 1, dark, { land: 0, blur: 0 }),
  at(20, 15, 1, light), at(30, 140, 2.2, light), at(47, 10, 9, light), at(-70, 0, 1, dark), at(20, -100, 1, dark, { blur: 1, land: .8, lit: 1, glow: 1, width: 8 })]

;(async () => {
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] })
  const page = await browser.newPage({ viewport: { width: 2000, height: 1600 } })
  await page.setContent('<body style="margin:0;display:grid;grid-template-columns:repeat(5,400px)">')
  const said = await page.evaluate(({ d, scenes }) => {
    const c = document.createElement('canvas'); c.width = 800; c.height = 1600
    const gl = c.getContext('webgl2', { antialias: true, premultipliedAlpha: true, preserveDrawingBuffer: true })
    const bytes = s => Uint8Array.from(atob(s), x => x.charCodeAt(0)), floats = s => new Float32Array(bytes(s).buffer)
    const program = n => {
      const p = gl.createProgram()
      for (const [k, s] of [[gl.VERTEX_SHADER, d.parts[n + '_VERTEX']], [gl.FRAGMENT_SHADER, d.parts[n + '_FRAGMENT']]]) {
        const h = gl.createShader(k); gl.shaderSource(h, s); gl.compileShader(h)
        if (!gl.getShaderParameter(h, gl.COMPILE_STATUS)) throw Error(n + ': ' + gl.getShaderInfoLog(h))
        gl.attachShader(p, h)
      }
      gl.linkProgram(p); if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw Error(n + ': ' + gl.getProgramInfoLog(p))
      return new Proxy({}, { get: (_, u) => u === 'id' ? p : gl.getUniformLocation(p, u) })
    }
    const P = Object.fromEntries(['BALL', 'LAND', 'WALL', 'LINE', 'CITY'].map(n => [n, program(n)]))
    const buffer = a => { const b = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, b); gl.bufferData(gl.ARRAY_BUFFER, a, gl.STATIC_DRAW); return b }
    const shape = (n, many, ...bs) => { const v = gl.createVertexArray(); gl.bindVertexArray(v)
      for (const [b, as] of bs) { gl.bindBuffer(gl.ARRAY_BUFFER, b); for (const [l, s, st, o, e] of as) { gl.enableVertexAttribArray(l); gl.vertexAttribPointer(l, s, gl.FLOAT, false, st * 4, o * 4); if (e) gl.vertexAttribDivisor(l, 1) } }
      return { v, n, many } }
    const sq = [buffer(new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1])), [[0, 2, 2, 0]]]
    const [land, walls, coast, borders, cities] = ['land', 'walls', 'coast', 'borders', 'cities'].map(k => floats(d[k]))
    const lines = a => shape(4, a.length / 6, sq, [buffer(a), [[1, 3, 6, 0, 1], [2, 3, 6, 3, 1]]])
    const S = { ball: shape(4, 0, sq), land: shape(land.length / 3, 0, [buffer(land), [[0, 3, 3, 0]]]), wall: shape(walls.length / 4, 0, [buffer(walls), [[0, 4, 4, 0]]]),
      coast: lines(coast), border: lines(borders), city: shape(4, cities.length / 4, sq, [buffer(cities), [[1, 4, 4, 0, 1]]]) }
    const m = document.createElement('canvas'); m.width = 2048; m.height = 1024; const x = m.getContext('2d'); x.beginPath()
    for (const r of d.rings) for (let i = 0; i < r.length; i += 2) x[i ? 'lineTo' : 'moveTo']((r[i] / 36000 + .5) * 2048, (.5 - r[i + 1] / 18000) * 1024)
    x.fillStyle = '#fff'; x.fill('evenodd'); const px = x.getImageData(0, 0, 2048, 1024).data, mask = new Uint8Array(2048 * 1024); for (let i = 0; i < mask.length; i++) mask[i] = px[i * 4 + 3]
    gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1)
    ;[[mask, 2048, 1024], [bytes(d.glow), 512, 256]].forEach(([p, w, h], u) => { gl.activeTexture(gl.TEXTURE0 + u); gl.bindTexture(gl.TEXTURE_2D, gl.createTexture()); gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, w, h, 0, gl.RED, gl.UNSIGNED_BYTE, p)
      if (!u) gl.generateMipmap(gl.TEXTURE_2D); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, u ? gl.LINEAR : gl.LINEAR_MIPMAP_LINEAR) })
    const paint = (s, mode) => { gl.bindVertexArray(s.v); s.many ? gl.drawArraysInstanced(mode, 0, s.n, s.many) : gl.drawArrays(mode, 0, s.n) }
    const W = c.width, H = c.height, T = gl.TRIANGLES, Q = gl.TRIANGLE_STRIP
    for (const s of scenes) {
      const r = Math.min(W, H) * .42 * s.zoom, sy = Math.sin(s.yaw), cy = Math.cos(s.yaw), sp = Math.sin(s.pitch), cp = Math.cos(s.pitch), f = s.fx
      const use = p => { gl.useProgram(p.id); gl.uniformMatrix3fv(p.uRot, false, [cy, sy * sp, -sy * cp, 0, cp, sp, sy, -cy * sp, cy * cp]); gl.uniform2f(p.uHalf, W / 2 / r, H / 2 / r); gl.uniform1f(p.uPx, 1 / r); gl.uniform1f(p.uTop, 1 + .02 / Math.max(1, s.zoom / 2))
        gl.uniform3fv(p.uAcc, s.acc); gl.uniform3fv(p.uBase, s.base); gl.uniform3fv(p.uInk, s.ink); gl.uniform1f(p.uLight, s.light); gl.uniform1i(p.uMask, 0); gl.uniform1i(p.uCities, 1)
        gl.uniform1f(p.uBlur, f.blur); gl.uniform1f(p.uLand, f.land); gl.uniform1f(p.uLit, f.lit); gl.uniform1f(p.uGlow, f.glow); gl.uniform1f(p.uGlowWidth, f.width); gl.uniform1i(p.uTaps, f.blur < .02 ? 4 : 12) }
      gl.viewport(0, 0, W, H); gl.depthMask(true); gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT); gl.enable(gl.DEPTH_TEST); gl.disable(gl.BLEND)
      if (f.land > .01) { use(P.LAND); paint(S.land, T) }
      use(P.BALL); paint(S.ball, Q); gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA); gl.depthMask(false)
      if (f.land > .01) { use(P.WALL); paint(S.wall, T) }
      gl.disable(gl.DEPTH_TEST)
      const stroke = (sh, half, a, soft, k) => { use(P.LINE); gl.uniform1f(P.LINE.uWidth, half); gl.uniform1f(P.LINE.uSoft, soft); gl.uniform4f(P.LINE.uColour, ...s.ink.map((v, i) => v + (s.acc[i] - v) * k), a); paint(sh, Q) }
      if (f.glow > .01) stroke(S.coast, 1.6 * f.width, f.glow * .45, 1, 1)
      stroke(S.border, .9, Math.min(.5, .2 + .02 * s.zoom), 0, f.lit * .6); stroke(S.coast, 1.1, .85, 0, f.lit)
      use(P.CITY); gl.uniform1f(P.CITY.uCloseness, Math.min(2.4, Math.max(.75, .7 + .35 * Math.log(1 + s.zoom)))); gl.uniform1i(P.CITY.uPicked, 1605); paint(S.city, Q)
      const i = new Image(); i.src = c.toDataURL(); i.style.cssText = `width:400px;background:rgb(${s.base.map(v => v * 255)})`; document.body.append(i)
    }
    return `${land.length / 9} land triangles, GL error ${gl.getError()}`
  }, { d: data, scenes })
  console.log(said)
  await page.waitForTimeout(300)
  await page.screenshot({ path: out })
  await browser.close()
})().catch(e => { console.error(String(e.message || e).slice(0, 2000)); process.exit(1) })
