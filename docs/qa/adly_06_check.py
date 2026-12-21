"""Standard library only. Accepted 0.5.0 APK as input, or use --built for 0.6.0."""
from collections import Counter
import argparse, csv, hashlib, io, json, re, wave
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
BASELINE = '8b8243f73f9b12298392fdd5b29c28b2b7cd879cce25d887f76d193dc72975e3'
LEGACY = '999b12d74b44e6e59c939f5f0976ad7f04c0439185a016724222e5a6946ba84b'
def check(ok, label):
    if not ok:
        raise ValueError(label)

def idx(rows, field='id'):
    table = {r[field]:r for r in rows}
    check(len(table)==len(rows),'duplicate '+field)
    return table

def pcm(data,path):
    with wave.open(io.BytesIO(data),'rb') as f:
        n=f.getnframes()
        buf=f.readframes(n)
        check((f.getnchannels(),f.getsampwidth(),f.getframerate())==(1,2,22050),path)
        check(n>0 and len(buf)==2*n and any(buf),'silent or truncated '+path)

def task(t):
    k=t['id']
    if 'correct_index' in t:
        check(0<=t['correct_index']<len(t['choices']),k)
    if 'accepted_orders' in t:
        check(t['accepted_orders'],k)
        for row in t['accepted_orders']:
            check(len(row)==t.get('pick',len(t['tiles'])) and not (Counter(row)-Counter(t['tiles'])),k)
    if t['type']=='edit':
        a,b=t['error_range_utf16']
        dat=t['draft'].encode('utf-16-le')
        check(dat[2*a:2*b].decode('utf-16-le')==t['error_text'],k)
        check((dat[:2*a]+t['choices'][t['correct_index']].encode('utf-16-le')+dat[2*b:]).decode('utf-16-le')==t['corrected'],k)
    if t['type']=='write':
        check(t['example_de'] and t['checks'] and all(a['tip_ru'] and a['question_ru'] for a in t['checks']),k)
        idx(t['checks'],'key')

def run(z,built):
    def get(n):
        return json.loads(z.read('assets/course/'+n+'.json').decode('utf-8-sig'))
    check(z.testzip() is None and len(z.namelist())==len(set(z.namelist())),'zip integrity')
    base,patch,pilot,daily,grammar,city=map(get,['Adly_course_ru_de','Adly_02R','Adly_03','Adly_04','Adly_04R_audio','Adly_05'])
    add=json.loads((ROOT/'ADLY_06_CONTENT.json').read_text(encoding='utf-8-sig'))
    check(add['version']=='06.1' and add['requires']==['0.1.0','02R.1','03.1','04.1','04R.1','05.1'],'versions')
    if built:
        check(get('Adly_06')==add,'Adly_06.json differs from reference')
    mods=idx(base['modules'])
    mods.update({m['stage']+'.check':m for m in base['checkpoints']})
    route=list(city['route'])
    for stage in base['stages'][2:]:
        route.extend(stage['modules']+[stage['modules'][0].split('.')[0]+'.check'])
    check(route==add['route'] and len(route)==len(set(route))==50,'route')
    check([sum(len(mods[k]['tasks']) for k in route[:n]) for n in (18,32,33,49,50)]==[140,252,258,386,392],'boundaries')
    raw=idx([x for k in route for x in mods[k]['tasks']])
    rep=idx(patch['replacements'])
    wr=idx(patch['writing'])
    check(set(add['task_overrides'])<={i for i in raw if i.startswith(('A2.','B1.'))},'override ids')
    tasks={}
    for i,t in raw.items():
        u=dict(rep.get(i,t))
        u.update(wr.get(i,{}))
        override=add['task_overrides'].get(i,{})
        check(set(override)<={'prompt','prompt_ru','example_de'},i)
        u.update(override)
        tasks[i]=u
        task(u)
    check(len(tasks)==392 and len({t['type'] for t in tasks.values()})==13 and all(t['type']!='speak' for t in tasks.values()),'tasks')
    check(Counter(t['grading'] for t in tasks.values())==dict(key=250,self=92,rubric=50),'grading')
    check(sum(len(t.get('checks',[])) for t in tasks.values())==135,'checks')
    f=add['forms'][0]
    check(f['task_id']=='A2.08.08' and [r['example_de'] for r in f['fields']]==['Tasche','blau','gestern','im Zug'],'form')
    check(all(q in tasks['B1.11.08']['example_de'] for q in ['R17','80 Euro','48 Euro','32 Euro']),'refund')
    words=idx(daily['words']+city['words']+add['words'])
    rules=idx(daily['rules']+city['rules']+add['rules'])
    links=idx(daily['task_links']+city['task_links']+add['task_links'],'task_id')
    check(len(words)==184 and len(rules)==99 and links.keys()==tasks.keys(),'daily coverage')
    check(len({(v['module_id'],v['lexicon_index']) for v in words.values()})==184,'word indexes')
    check({w['module_id'] for w in words.values() if w['de']=='ausfallen'}=={'A2.02','B1.03'},'two senses')
    for w in words.values():
        u=mods[w['module_id']]['lexicon'][w['lexicon_index']]
        check(all(w[j]==u[j] for j in ('de','ru')) and w['rule_id'] in rules,w['id'])
    for k,l in links.items():
        check(l['rule_ids'] and set(l['rule_ids'])<=rules.keys() and set(l['word_ids'])<=words.keys(),k)
    for k in route[18:]:
        if k.endswith('check'):
            continue
        t=tasks[k+'.02']
        ref={u['de']:u['ru'] for u in mods[k]['lexicon']}
        check({de:t['right_ru'][j] for de,j in zip(t['left_de'],t['correct_right_indices'])}==ref,k)
        check(sorted(tasks[k+'.06']['lexicon_indices'])==[0,1,2,3],k)
        for suffix in ['.02','.06']:
            check({words[i]['de'] for i in links[k+suffix]['word_ids']}==set(ref),k)
    for r in rules.values():
        p=r['practice']
        check(len(r['examples'])==2 and 0<=p['correct_index']<len(p['choices']),r['id'])
    idx([r['practice'] for r in rules.values()])
    phones=idx(grammar['rules']+city['pronunciation']+add['pronunciation'],'rule_id')
    check(len(phones)==46 and phones.keys()=={k for k,r in rules.items() if r['category']=='phonetics'},'phonetics')
    check(set(add['phonetics_questions_ru'])=={k+'.03' for k in route[18:] if 'check' not in k},'self questions')
    for k,v in phones.items():
        check([x['text_de'] for x in v['examples']]==[x['de'] for x in rules[k]['examples']],k)
    sources={k:t['script_de'] for k,t in tasks.items() if k.startswith(('A2.','B1.')) and 'script_de' in t}
    cases=idx(add['checkpoints'])
    check(set(cases)=={'A2.check','B1.check'},'checkpoints')
    for k,ch in cases.items():
        a2=k=='A2.check'
        check(ch['play_limit']==2 and len(idx(ch['variants'],'variant_id'))==2,k)
        for n,v in enumerate(ch['variants']):
            rows=v['tasks']
            check([t['id'] for t in rows]==[k+'.'+str(i) for i in range(1,7)],k)
            check([t['type'] for t in rows]==['listen','listen','read','read','chat' if a2 else 'reply_tiles','write'],k)
            check(v['reading_de'] and v['listening_de'] and v['audio_key'] not in sources,k)
            sources[v['audio_key']]=v['listening_de']
            if n==0:
                check(v['variant_id']=='base' and all(v[x]==mods[k][x] for x in ('reading_de','listening_de')),k)
            else:
                check(all(v[x]!=ch['variants'][0][x] for x in ('reading_de','listening_de')),k)
            key=([0,0,1,1,1],[2,1,0,2,0]) if a2 else ([0,1,2,1],[1,0,2,0])
            check([t['correct_index'] for t in rows if 'correct_index' in t]==key[n],k+' key')
            for t in rows:task(t)
            count=len(rows[5]['example_de'].split())
            check(len(rows[5]['checks'])==4 and (30<=count<=45 if a2 else 80<=count<=100),k+' letter')
    with (ROOT/'ADLY_06_AUDIO.csv').open(encoding='utf-8-sig',newline='') as f:
        audio=idx(list(csv.DictReader(f)),'path')
    check(len(audio)==257 and sources.keys()==add['lesson_audio'].keys(),'manifest')
    used=set()
    def clip(path,text,voice='A'):
        check(re.fullmatch(r'audio/(?:words/|grammar/)?[A-Za-z0-9._-]+\.wav',path),path)
        check(audio[path]['text_de']==text and audio[path]['speaker']==voice,path)
        check(audio[path]['spoken_de'].strip() and not re.search(r'\d',audio[path]['spoken_de']),path)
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
    new={'assets/'+q for q in audio}
    old=sorted(p for p in z.namelist() if (p.startswith('assets/course/') and p.endswith('.json') and
              p!='assets/course/Adly_06.json') or (p.endswith('.wav') and p not in new))
    digest=hashlib.sha256()
    for path in old:
        data=z.read(path)
        digest.update(path.encode()+hashlib.sha256(data).digest())
        if path.endswith('.wav'):pcm(data,path)
    check(len(old)==198 and digest.hexdigest()==LEGACY,'legacy assets changed')
    if built:
        for path in new:pcm(z.read(path),path)
    print('OK: 392 tasks, 184 entries, 99 articles, 46 phonetics, two variants per new test.')
    print('449 PCM files verified.' if built else '192 old WAV verified, 257 planned. No new audio or Android UI tested.')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk',type=Path)
    parser.add_argument('--built',action='store_true')
    args=parser.parse_args()
    if not args.built:
        check(hashlib.sha256(args.apk.read_bytes()).hexdigest()==BASELINE,'expected accepted APK 0.5.0 (8)')
    with ZipFile(args.apk) as apk:
        run(apk,args.built)
