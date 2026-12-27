// Every text of the app must have its translations, with the same places for numbers and names.
const assert = require('node:assert/strict'), fs = require('node:fs'), path = require('node:path');
const main = path.join(__dirname,'..','app/src/main');
const java = path.join(main,'java/app/onlybackup');
const read = file=>fs.readFileSync(file,'utf8').replace(/\r\n/g,'\n');
const value = literal=>{ try { return JSON.parse(literal); } catch (_) { return literal; } };
const LITERAL = /"(?:[^"\\\n]|\\.)*"/g;

// The arguments of a call, up to its closing bracket.
function calls(source,name) {
  const found = [];
  for (let at=source.indexOf(name);at>=0;at=source.indexOf(name,at+1)) {
    if (/\w/.test(source[at-1] || '') && /\w/.test(name[0])) continue;
    let depth = 0, end = at+name.length-1, quoted = false;
    for (;end<source.length;end++) {
      const c = source[end];
      if (quoted) { if (c === '\\') end++; else if (c === '"') quoted = false; continue; }
      if (c === '"') quoted = true;
      else if (c === '(') depth++;
      else if (c === ')' && !--depth) break;
    }
    found.push(source.slice(at+name.length,end));
  }
  return found;
}
// Not words: names of settings, tags, addresses and marks.
const NOT_TEXT = /^(?:onlybackup.*|[\s·:\n•♥/]*|package:|text\/plain|Problem in OnlyBackup |OnlyBackup( GitHub| )?|\n\nGPLv3| · beta| · |Backup|Apps-|app\.onlybackup\..*)$/;
const used = new Set(), literals = new Set();
for (const file of fs.readdirSync(java)) {
  const source = read(path.join(java,file));
  for (const literal of source.match(LITERAL) || []) literals.add(value(literal));
  const add = args=>{ for (const literal of args.match(LITERAL) || []) if (!NOT_TEXT.test(value(literal))) used.add(value(literal)); };
  if (file === 'Texts.java') { add('"%s h" "%s min"'); continue; }
  // The names of the kinds, with what each of them is.
  if (file === 'Kind.java') for (const [,title,summary] of source.matchAll(/^    [A-Z]+\(("[^"]*"), ("[^"]*")/gm)) add(title+' '+summary);
  for (const call of ['Texts.t(','toast(']) calls(source,call).forEach(add);
  // Only what is written in the call itself, not what an action inside it does.
  for (const call of ['.setTitle(','.setSubtitle(','.setMessage(','.setPositiveButton(','.setNegativeButton(','.setNeutralButton(',
      'button(','title(','text(','.group(','.entry(','.toggle(','chooseKinds(','choose(','.start(','problem('])
    calls(source,call).forEach(args=>add(args.split('->')[0].replace(/Texts\.t\([\s\S]*/,'').replace(/(?:setTag|put|getString|equals|startsWith)\([^)]*\)/g,'')));
  for (const [,names] of source.matchAll(/\bString\[\] (?:NAMES|SCHEDULES)\s*=\s*\{([^}]*)\}/g)) add(names);
  for (const [,chosen] of source.matchAll(/\b(?:failure|step) = ([^;]+);/g)) add(chosen);
}
const strings = [...read(path.join(main,'res/values/update_strings.xml')).matchAll(/<string name="\w+"[^>]*>([\s\S]*?)<\/string>/g)]
  .map(([,text])=>text.replace(/\\'/g,"'"));
for (const text of strings) { literals.add(text); if (text !== 'OnlyBackup %1$s') used.add(text); }
if (process.argv[2] === 'list') { console.log(JSON.stringify([...used],null,1)); process.exit(0); }

// The languages of the other Only apps.
const wanted = 'ar cs da de el en es es-419 fi fil fr he hi hu id it ja ko nb nl pl pt pt-BR ro ru sv th tr uk vi zh-CN zh-TW'.split(' ');
const folder = path.join(main,'assets/languages');
const languages = fs.readdirSync(folder).map(name=>name.replace('.json','')).sort();
assert.deepEqual(languages,wanted.filter(language=>language !== 'en'));
const list = name=>[...read(path.join(java,'Texts.java')).match(new RegExp(name + ' = List\\.of\\(([\\s\\S]*?)\\);'))[1].matchAll(/"([^"]+)"/g)].map(match=>match[1]);
assert.deepEqual(list('CODES').sort(),wanted);
assert.equal(new Set(list('NAMES')).size,wanted.length);
const places = text=>(text.match(/%(?:\d+\$)?[sd]/g) || []).sort();
for (const language of languages) {
  const texts = JSON.parse(read(path.join(folder,language+'.json')));
  assert.deepEqual([...used].filter(english=>!(english in texts)),[],`${language} lacks texts`);
  assert.deepEqual(Object.keys(texts).filter(english=>!literals.has(english)),[],`${language} has texts that no longer exist`);
  for (const [english,text] of Object.entries(texts)) {
    assert.ok(text.trim(),`"${english}" is empty in ${language}`);
    assert.deepEqual(places(text),places(english),`"${english}" lost a number or name in ${language}`);
    assert.equal(text.split('\n\n').length,english.split('\n\n').length,`"${english}" lost a paragraph in ${language}`);
  }
}
console.log(`PASS: ${used.size} texts in ${languages.length} languages, none missing.`);
