"""Builds an invented database for every older version from the committed table definitions. usage: old_data.py FOLDER"""
import sqlite3,json,uuid,os,random,sys
from pathlib import Path
HERE=Path(__file__).parent; S=str(HERE.parent.parent/'android/app/schemas/dev.readonmob.reader.data.ReaderDatabase/%d.json'); OUT=sys.argv[1]
def U(k,n): return str(uuid.uuid5(uuid.NAMESPACE_OID,f'{k}-{n}'))
books=[dict(zip(('id','title','author','wordCount','importedAtMillis'),b)) for b in json.load(open(HERE/'books.json',encoding='utf-8'))]
r=random.Random(7); T=1_760_000_000_000; day=20400
W='the quiet river ran past an old mill where nobody had written a word since summer "it’s fine" she said — नमस्ते 📖'.split()
def words(n): return ' '.join(r.choice(W) for _ in range(n))
rows={}
rows['books']=[dict(b,bookplateId='plate.ivy' if i%9==0 else None,bookmarkDesignId='ribbon.red' if i%7==0 else None,comicPageCount=0,finishedPlace=i%5 if i%3==0 else None) for i,b in enumerate(books)]
B=[b['id'] for b in books]; N=[max(400,b['wordCount']) for b in books]
rows['reading_runs']=[dict(id=U('run',i),bookId=B[i%200],startedAtMillis=T+i,finishedAtMillis=T+9*i+5 if i%5==0 else None,resumeWord=r.randrange(N[i%200]),resumePageIndex=None,activeMillis=i*1000) for i in range(260)]
rows['read_word_ranges']=[dict(runId=U('run',i),startWord=s,endWordExclusive=s+40) for i in range(260) for s in (0,100,250)]
rows['note_categories']=[dict(id=U('cat',i),name=n,colorArgb=c,createdAtMillis=T+i) for i,(n,c) in enumerate([('Ideas',0xFF4F6BED),('People',0xFF2E7D32),('Places to see',0xFFC62828),('शब्द',0xFF6A1B9A),('Funny',0xFFF9A825),('Never used',0xFF00838F)])]
rows['notes']=[dict(id=U('note',i),bookId=B[i%200],startWord=i%300,endWordExclusive=i%300+6,pageIndex=None,excerpt=words(6) if i%4 else None,body=words(5+i%60) if i%11 else '',createdAtMillis=T+i,updatedAtMillis=T+2*i,categoryId=U('cat',i%5) if i%3 else None,starred=i%6==0,isQuote=i%8==0,paperTone='legal' if i%10==0 else None) for i in range(3000)]
rows['shelves']=[dict(id=U('shelf',i),name=n,position=i,createdAtMillis=T+i) for i,n in enumerate(['Favourites','To read again','Summer','मेरी किताबें'])]
rows['shelf_books']=[dict(shelfId=U('shelf',s),bookId=B[(s*13+i)%200],position=i) for s in range(4) for i in range(12)]
rows['bookmarks']=[dict(id=U('mark',i),bookId=B[i%200],wordOffset=i%390,label=words(3) if i%2 else None,createdAtMillis=T+i) for i in range(600)]
rows['journal_sections']=[dict(id=U('sec',i),title=n,position=i,createdAtMillis=T+i) for i,n in enumerate(['Days','Letters to myself','Third book'])]
rows['journal_entries']=[dict(id=U('entry',i),sectionId=U('sec',i%3),noteId=U('note',i) if i%2 else None,bookId=B[i%200] if i%2 else None,startWord=i%300 if i%2 else None,excerpt=words(6) if i%2 else None,reflection=words(80),position=i//3,createdAtMillis=T+i,updatedAtMillis=T+3*i) for i in range(120)]
rows['vocabulary']=[dict(id=U('word',i),word=f'word{i}',language='en',pronunciation='/wɜːd/' if i%2 else None,definition=words(9),bookId=B[i%200] if i%5 else None,startWord=i if i%5 else None,createdAtMillis=T+i) for i in range(300)]
rows['reading_activity_days']=[dict(dayEpoch=day+i,activeMillis=60000*(i%50+1),creditedWords=200*(i%30+1)) for i in range(400)]
rows['earned_badges']=[dict(badgeId=b,earnedAtMillis=T+i,grantKind='legacy',seen=1) for i,b in enumerate(['first_read','ten_notes','seven_days'])]
rows['highlights']=[dict(id=U('hl',i),originalMarkId=U('hl',i),bookId=B[i%200],startWord=(i//200)*20,endWordExclusive=(i//200)*20+9,startChapterIndex=1,startBlockIndex=2,startCharOffset=3,endChapterIndex=1,endBlockIndex=2,endCharOffset=60,markerId=['honey','sage','sky'][i%3],noteId=U('note',i) if i%4==0 else None,createdAtMillis=T+i,updatedAtMillis=T+i,categoryId=None) for i in range(1500)]
nd=lambda i:json.dumps(dict(bookId=B[i],startWord=5,endWordExclusive=9,excerpt='a b c d',body='Half a note '+words(8),categoryId=U('cat',i),starred=True,isQuote=False,paperTone=None,linkedHighlightIds=[]),ensure_ascii=False)
jd=lambda i:json.dumps(dict(sectionId=U('sec',i),noteId=None,bookId=None,startWord=None,excerpt=None,reflection='Half a page '+words(30),selectionStart=4,selectionEnd=5),ensure_ascii=False)
rows['writing_drafts']=[dict(id=U('dn',i),kind='note',targetId=None,bookId=B[i],startWord=5,endWordExclusive=9,sectionId=None,payloadVersion=1,payloadJson=nd(i),updatedAtMillis=T,baseRevisionMillis=None) for i in range(3)]+[dict(id=U('dj',i),kind='journal_entry',targetId=None,bookId=None,startWord=None,endWordExclusive=None,sectionId=U('sec',i),payloadVersion=1,payloadJson=jd(i),updatedAtMillis=T,baseRevisionMillis=None) for i in range(2)]
rows['goal_revisions']=[dict(id=U('goal',i),familyId=U('fam',i),goalType=g,target=t,startEpochDay=day,endEpochDayExclusive=None,zoneId='Europe/Amsterdam',includeRereads=0,createdAtMillis=T) for i,(g,t) in enumerate([('daily_minutes',10),('yearly_books',12)])]
rows['goal_periods']=[dict(familyId=U('fam',0),periodKey=f'day:{day+i}',revisionId=U('goal',0),goalType='daily_minutes',startEpochDay=day+i,endEpochDayExclusive=day+i+1,target=10,actual=i%20,state='completed' if i%20>=10 else 'missed',completedAtMillis=T if i%20>=10 else None,updatedAtMillis=T,seen=1) for i in range(120)]
rows['journal_appearance']=[dict(id=1,leather='forest',title='Field notes',paper='ruled',font='system_serif',trimId='desk.trim')]
rows['journal_stickers']=[dict(id=U('stick',i),coverId=1,asset='aviary.sticker.1',x=.1+.2*i,y=.3,width=.15,rotation=-12.5*i,layer=i) for i in range(4)]
rows['usual_categories']=[dict(id=c['id'],name=c['name'],colorId=k,position=i,updatedAtMillis=T) for i,(c,k) in enumerate(zip(rows['note_categories'][:5],['blue','green','red','purple','yellow']))]
rows['book_categories']=[dict(bookId=b,id=c['id'],name=c['name'],colorId=c['colorId'],position=c['position'],createdAtMillis=T,updatedAtMillis=T) for b in B for c in rows['usual_categories']]
rows['journal_books']=[dict(sectionId=x['id'],cloth='forest',stamp='none',edge='plain',paper='ruled',font='literata',coverTitle=x['title'],updatedAtMillis=T) for x in rows['journal_sections']]
rows['journal_book_stickers']=[dict(sectionId=U('sec',0),id=x['id'],asset=x['asset'],x=x['x'],y=x['y'],width=x['width'],rotation=x['rotation'],layer=x['layer']) for x in rows['journal_stickers']]
LAST=max(int(p.stem) for p in Path(S%1).parent.glob('*.json'))
for n in range(1,LAST):
    s=json.load(open(S%n,encoding='utf-8'))['database']; os.makedirs(f'{OUT}/v{n}',exist_ok=True); p=f'{OUT}/v{n}/reader.db'
    if os.path.exists(p): os.remove(p)
    c=sqlite3.connect(p); c.execute('pragma foreign_keys=on'); count={}
    c.execute("CREATE TABLE android_metadata (locale TEXT)"); c.execute("INSERT INTO android_metadata VALUES ('en_US')")
    for e in s['entities']:
        t=e['tableName']; c.execute(e['createSql'].replace('${TABLE_NAME}',t))
        for i in e.get('indices',[]): c.execute(i['createSql'].replace('${TABLE_NAME}',t))
    for e in s['entities']:
        t=e['tableName']; cols=[f['columnName'] for f in e['fields']]
        if n>=10 and t=='highlights':
            for i,h in enumerate(rows[t]): h['categoryId']=U('cat',i%5)
        for row in rows.get(t,[]): c.execute(f"insert into `{t}` ({','.join(cols)}) values ({','.join('?'*len(cols))})",[row.get(k) for k in cols])
        count[t]=len(rows.get(t,[]))
    for q in s['setupQueries']: c.execute(q)
    c.execute(f'pragma user_version={n}'); c.commit(); assert not c.execute('pragma foreign_key_check').fetchall(); c.close()
    empty=[k for k,v in count.items() if not v and k!='read_comic_pages']
    print(n,sum(count.values()),'rows',f'| no invented rows yet for {empty}, add them here' if empty else '')
