"""EMULATOR only. Arrange the invented library like the approved Reading and Library pictures. Run load200.py first."""
import sys,json; sys.path.insert(0,'scripts/out/identity-build')
from trip import *
assert S.startswith('emulator-')
c=pull()
top=c.execute('select max(importedAtMillis) from books').fetchone()[0]
def book(title,skip=()):
    rows=[r for r in c.execute('select id,wordCount from books where title=? collate nocase order by importedAtMillis desc',(title,)) if r[0] not in skip]
    return rows[0] if rows else None
AT=[('To The Lighthouse',.44),('Emma',.72),('The Secret Garden',0),('Moby Dick',.31),('Frankenstein',.18),('Ulysses',.08),('Crime And Punishment',.57)]
used=set()
for i,(t,p) in enumerate(AT):
    b=book(t)
    if not b: print('missing',t); continue
    used.add(b[0]); w=int(b[1]*p)
    c.execute('update books set importedAtMillis=? where id=?',(top+100-i,b[0])); c.execute('delete from shelf_books where bookId=?',(b[0],))
    run=c.execute('select id from reading_runs where bookId=? order by startedAtMillis desc limit 1',(b[0],)).fetchone()
    assert run,t
    c.execute('update reading_runs set finishedAtMillis=null,resumeWord=? where bookId=?',(w,b[0]))
    if i==0: lead=(b[0],w)
SH={'Changed my mind':['Anna Karenina','The Great Gatsby','The Age Of Innocence'],'For rainy days':['Alice in Wonderland','Persuasion','Pride And Prejudice'],'Read on trains':['Treasure Island','The Call Of The Wild','The Adventures of Sherlock Holmes'],'Favorites':['Mrs Dalloway','Walden','My Antonia']}
c.execute('delete from shelf_books'); have={n:i for i,n in c.execute('select id,name from shelves')}
for pos,(n,books) in enumerate(SH.items()):
    if n not in have:
        have[n]='00000000-0000-4000-8000-%012d'%pos; c.execute('insert into shelves(id,name,position,createdAtMillis) values(?,?,?,?)',(have[n],n,pos,top))
    c.execute('update shelves set position=? where id=?',(pos,have[n]))
    for k,t in enumerate(books):
        b=book(t,used)
        if not b: b=book('Persuasion',used); print('no',t)
        used.add(b[0]); c.execute('update reading_runs set finishedAtMillis=startedAtMillis+1 where bookId=?',(b[0],)); c.execute('insert into shelf_books(shelfId,bookId,position) values(?,?,?)',(have[n],b[0],k))
push(c)
f=f'files/library/books/{lead[0]}/index/index.json'; d=json.loads(sh(f'run-as {P} cat {f}'))
sec=[s for s in d['sections'] if s['wordCount']]; at=0
starts=[s.get('wordStart',s.get('startWord')) for s in sec]
cur=max((s for s,w in zip(sec,starts) if w is not None and w<=lead[1]),key=lambda s:s.get('wordStart',s.get('startWord')))
cur['title']='The Window'; print({k:cur[k] for k in cur if k!='blocks'})
sp.run(['adb','-s',S,'shell',f"run-as {P} sh -c 'cat > {f}'"],input=json.dumps(d).encode(),timeout=20)
style(theme='paper',dark=False,font_size=21,reading_style_update_1_done=True,last_opened_book=lead[0])
sh('wm density 443')
