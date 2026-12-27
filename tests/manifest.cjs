// Google Play Protect refuses to install a downloaded app that asks for any of these.
const assert = require('node:assert/strict'), fs = require('node:fs'), path = require('node:path');
const manifest = fs.readFileSync(path.join(__dirname,'..','app/src/main/AndroidManifest.xml'),'utf8');
for (const blocked of ['BIND_NOTIFICATION_LISTENER_SERVICE','BIND_ACCESSIBILITY_SERVICE'])
  assert.ok(!manifest.includes('android.permission.' + blocked),`${blocked} would stop OnlyBackup from installing`);
console.log('PASS: nothing that blocks installing.');

// The normal version asks for nothing about messages; all of that is in the message version's own manifest.
const extra = fs.readFileSync(path.join(__dirname,'..','app/src/messages/AndroidManifest.xml'),'utf8');
for (const words of ['READ_SMS','SEND_SMS','RECEIVE_SMS','RECEIVE_MMS','RECEIVE_WAP_PUSH','READ_CELL_BROADCASTS','BROADCAST_SMS','android.provider.Telephony','sendto']) {
  assert.ok(!manifest.toLowerCase().includes(words.toLowerCase()),`${words} is in the normal version`);
  assert.ok(extra.toLowerCase().includes(words.toLowerCase()),`${words} is missing from the message version`);
}
console.log('PASS: messages are only in the message version.');
