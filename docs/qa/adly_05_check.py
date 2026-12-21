"""Offline ADLY-05 content check. Run on 0.4.1, then on the new APK with --built."""
import argparse, csv, hashlib, io, json, re, wave
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
BASELINE = 'd9f04f956a2bc707835be1e6f07003ef2f126bfcbfc6bae6bed5f4d9bbdd2fa9'
# Combined digest over sorted names and individual byte digests of the original 5 JSON and 69 WAV.
LEGACY = '11b27625183100f2c4b06d56fd68edfad5d4072f66e16dc1555d5fe1d538b061'
def check(ok, label):
    if not ok:
        raise ValueError(label)

def index(rows, field='id'):
    table = {row[field]: row for row in rows}
    check(len(table)==len(rows), 'duplicate '+field)
    return table

def pcm(data, path):
    with wave.open(io.BytesIO(data),'rb') as f:
        n=f.getnframes()
        raw=f.readframes(n)
        check((f.getnchannels(),f.getsampwidth(),f.getframerate())==(1,2,22050),path)
        check(n>0 and len(raw)==2*n and any(raw), 'empty/truncated '+path)

def bonus(game, finish):
    nodes=index(game['nodes'])
    check(game['after_module']=='A1.08' and game['entry']=='time' and game['finish']['target']=='time','hof8 entry')
    plan={'time':['time_hint','route','time_hint'],'route':['cafe','garden'],
          'cafe':['cafe_hint','cafe_hint','locker'],'garden':['locker','garden_hint','garden_hint'],
          'locker':['locker_hint','reply','locker_hint'],'reply':['reply_hint','reply_hint','finish']}
    check(nodes.keys()==plan.keys(),'bonus nodes')
    for k,node in nodes.items():
        check([x['target'] for x in node['actions']]==plan[k],k)
        if k!='route':
            h=node['retry']
            check(h['id']==k+'_hint' and h['target']==k and h['hint_ru'].strip(),k+' retry')
    check(''.join(nodes['locker']['actions'][1]['label'].split())=='2805','locker code')
    check(finish['type']=='reply_tiles' and finish['grading']=='key' and finish['id']=='hof8.finish','final type')
    check([' '.join(o) for o in finish['accepted_orders']]==[game['finish']['example_de']],'final answer')

def run(z, built):
    def get(n):
        return json.loads(z.read('assets/course/'+n+'.json').decode('utf-8-sig'))
    check(z.testzip() is None and len(z.namelist())==len(set(z.namelist())),'zip integrity')
    base,patch,pilot,daily,grammar=map(get,['Adly_course_ru_de','Adly_02R','Adly_03','Adly_04','Adly_04R_audio'])
    add=json.loads((ROOT/'ADLY_05_CONTENT.json').read_text(encoding='utf-8-sig'))
    if built:
        check(get('Adly_05')==add,'Adly_05.json differs from reference')
    mods=index(base['modules'])
    mods.update({m['stage']+'.check':m for m in base['checkpoints']})
    check(len(index([t for m in mods.values() for t in m['tasks']]))==392,'base')
    route=pilot['route']+base['stages'][1]['modules'][1:]+['A1.check']
    check(route==add['route'] and len(route)==len(set(route))==18,'route')
    rep=index(patch['replacements'])
    wr=index(patch['writing'])
    tasks={t['id']:dict(rep.get(t['id'],t),**wr.get(t['id'],{})) for k in route for t in mods[k]['tasks']}
    check(len(tasks)==140 and len(set(t['type'] for t in tasks.values()))==13,'task count')
    check(Counter(t['grading'] for t in tasks.values())==dict(key=90,self=32,rubric=18),'grading')
    check(sum(len(t.get('checks',[])) for t in tasks.values())==40,'writing checks')
    check(tasks['A1.check.5']['type']=='chat' and tasks['A1.check.6']['type']=='write','A1 test')
    check({k:t['correct_index'] for k,t in tasks.items() if t['type']=='decide'}==
          {'A1.04.05':2,'A1.05.05':1,'A1.11.05':0},'decide')
    check({k for k,t in tasks.items() if t['type']=='order'}=={'A1.06.05','A1.07.05'},'order')
    bonus(base['bonus_game'],add['bonus_finish'])
    for t in list(tasks.values())+[add['bonus_finish']]:
        check(t['type']!='speak',t['id'])
        if t['type'] in ('order','build','reply_tiles'):
            check(t['accepted_orders'],t['id'])
            for row in t['accepted_orders']:
                check(len(row)==t.get('pick',len(t['tiles'])) and not (Counter(row)-Counter(t['tiles'])),t['id'])
    words=index(daily['words']+add['words'])
    rules=index(daily['rules']+add['rules'])
    links=index(daily['task_links']+add['task_links'],'task_id')
    check(len(words)==64 and len(rules)==39 and links.keys()==tasks.keys(),'daily coverage')
    check(len({(w['module_id'],w['lexicon_index']) for w in words.values()})==64,'lexicon indexes')
    for w in words.values():
        le=mods[w['module_id']]['lexicon'][w['lexicon_index']]
        check(all(w[k]==le[k] for k in ('de','ru')) and w['rule_id'] in rules,w['id'])
    for k,l in links.items():
        check(l['rule_ids'] and set(l['rule_ids'])<=rules.keys() and set(l['word_ids'])<=words.keys(),k)
    for r in rules.values():
        p=r['practice']
        check(len(r['examples'])==2 and 0<=p['correct_index']<len(p['choices']),r['id'])
    index([r['practice'] for r in rules.values()])
    phones=index(grammar['rules']+add['pronunciation'],'rule_id')
    check(len(phones)==16 and phones.keys()=={k for k,r in rules.items() if r['category']=='phonetics'},'phonetics')
    check(set(add['phonetics_questions_ru'])=={k+'.03' for k in route[6:-1]},'self questions')
    for k,v in phones.items():
        check([x['text_de'] for x in v['examples']]==[x['de'] for x in rules[k]['examples']],k)
    sources={k:t['script_de'] for k,t in list(tasks.items())[46:] if 'script_de' in t}
    sources['A1.check']=mods['A1.check']['listening_de']
    with (ROOT/'ADLY_05_AUDIO.csv').open(encoding='utf-8-sig',newline='') as f:
        audio=index(list(csv.DictReader(f)),'path')
    check(len(audio)==123 and sources.keys()==add['lesson_audio'].keys(),'manifest')
    used=set()
    def clip(path,text,voice='A'):
        check(re.fullmatch(r'audio/(?:words/|grammar/)?[A-Za-z0-9._-]+\.wav',path),path)
        check(audio[path]['spoken_de']==text and audio[path]['speaker']==voice,path)
        used.add(path)
    for k,lines in sources.items():
        files=add['lesson_audio'][k]
        check(len(lines)==len(files),k)
        for line,row in zip(lines,files):
            text,voice=(line,'A') if isinstance(line,str) else (line['text_de'],line['speaker'])
            check(text==row['text_de'],k)
            clip(row['path'],text,voice)
    for w in add['words']:
        clip(w['audio_path'],w['spoken_de'])
    for r in add['pronunciation']:
        for row in r['words']+r['examples']:
            clip(row['path'],row['text_de'])
    check(used==audio.keys(),'orphan WAV')
    old=sorted(p for p in z.namelist() if (p.startswith('assets/course/') and p.endswith('.json') and
              p!='assets/course/Adly_05.json') or (p.endswith('.wav') and p not in {'assets/'+q for q in audio}))
    digest=hashlib.sha256()
    for path in old:
        digest.update(path.encode()+hashlib.sha256(z.read(path)).digest())
    check(len(old)==74 and digest.hexdigest()==LEGACY,'legacy assets changed')
    if built:
        for path in audio:
            pcm(z.read('assets/'+path),path)
    print('OK: 140 tasks, 64 words, 39 topics, 16 phonetics, cafe + garden graph, 69 old WAV.')
    print('123 added PCM files verified.' if built else '123 clips planned. No new audio or Android UI tested.')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--built',action='store_true')
    args=parser.parse_args()
    if not args.built:
        check(hashlib.sha256(args.apk.read_bytes()).hexdigest()==BASELINE,'expected accepted APK 0.4.1 (7)')
    with ZipFile(args.apk) as apk:
        run(apk,args.built)
