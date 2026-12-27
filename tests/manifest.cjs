// Google Play Protect refuses to install a downloaded app that asks for any of these.
const assert = require('node:assert/strict'), fs = require('node:fs'), path = require('node:path');
const manifest = fs.readFileSync(path.join(__dirname,'..','app/src/main/AndroidManifest.xml'),'utf8');
for (const blocked of ['READ_SMS','RECEIVE_SMS','BIND_NOTIFICATION_LISTENER_SERVICE','BIND_ACCESSIBILITY_SERVICE'])
  assert.ok(!manifest.includes('android.permission.' + blocked),`${blocked} would stop OnlyBackup from installing`);
console.log('PASS: nothing that blocks installing.');
