import json,re,sys
d=sys.argv[1]+'/'
keys=json.load(open(d+'keys.json'))
rows=[]
for f in ['t1.txt','t2.txt']:
    for line in open(d+f, encoding='utf-8').read().split('\n'):
        if not line.strip(): continue
        parts=line.split(' ||| '); rows.append((keys[int(parts[0])], parts[1], parts[2]))
for line in open(d+'extra.txt', encoding='utf-8').read().split('\n'):
    if not line.strip(): continue
    k,h,r=line.split(' ||| '); rows.append((k,h,r))
bad=0
for k,h,r in rows:
    ph=sorted(re.findall(r'%\d+\$s|%%',k))
    for v in (h,r):
        if sorted(re.findall(r'%\d+\$s|%%',v))!=ph: print('MISMATCH',k,v); bad+=1
def lit(s): return '"'+s.replace('"','\\"').replace('$','\\$')+'"'
out=['package am.myfinance.core.i18n','','// Generated. Keys are English UI templates (see tr()).','object Translations {']
for name,col in (('hy',1),('ru',2)):
    out.append(f'    val {name}: Map<String, String> = hashMapOf(')
    seen=set()
    for row in rows:
        if row[0] in seen: continue
        seen.add(row[0]); out.append(f'        {lit(row[0])} to {lit(row[col])},')
    out.append('    )')
out.append('}')
open('/home/user/outofstock1122/core/src/main/kotlin/am/myfinance/core/i18n/Translations.kt','w',encoding='utf-8').write('\n'.join(out)+'\n')
print(len(rows),'rows, mismatches',bad)
