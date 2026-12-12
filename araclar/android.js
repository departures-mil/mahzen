'use strict';
// WebView cannot fetch GitHub release assets across origins. Mirror the
// verified release and generate the old phone feed from that same manifest.
const fs = require('node:fs'), assert = require('node:assert/strict');
const {version} = require('../package.json');
const file = 'Mahzen-' + version + '-android-web.html';
const page = fs.readFileSync('kaynak/android/index.html','utf8')
  .replace('const APP_VERSION="__VERSION__";','const APP_VERSION="'+version+'";');
assert(page.includes('const APP_VERSION="'+version+'";'));
const sha = require('node:crypto').createHash('sha256').update(page).digest('hex');
if (!process.argv[2]) {
  fs.mkdirSync('cikti',{recursive:true});
  fs.writeFileSync('cikti/android.html',page);
} else {
  const raw = fs.readFileSync(process.argv[2]);
  const m = JSON.parse(raw), a = m.assets['android-web'];
  assert.equal(m.app,'mahzen');
  assert.equal(m.version,version);
  assert.equal(a.file,file);
  assert.equal(a.sha256,sha);
  assert.equal(a.size,Buffer.byteLength(page));
  assert.equal(m.schema,1);
  assert(m.assets['win-app'] && m.notes.tr);
  const old = require('../guncelleme/son.json');
  assert(version.localeCompare(old.surum,'en',{numeric:true})>=0);
  fs.writeFileSync('guncelleme/'+file,page);
  fs.writeFileSync('guncelleme/latest.json',raw);
  fs.writeFileSync('guncelleme/son.json',JSON.stringify({
    surum:version,notlar:m.notes.tr,dosya:file,yerel:1,sha,boyut:a.size
  },null,1)+'\n');
}
