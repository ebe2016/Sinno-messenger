#!/usr/bin/env python3
"""Builds knowledge/svt-site.txt: the FULL text of every public page of svt.ac.tz (rendered by headless
Chrome) plus the site's public timetable/course database rows, as plain text. No selection, no fields."""
import re,html,json,datetime,subprocess,os,sys
HERE=os.path.dirname(os.path.abspath(__file__)); RAW=HERE+'/raw/dom'
PAGES=[("",'Home page'),("courses",'Courses list'),("timetable",'Timetable (upcoming sessions)'),("about",'About us'),("contact",'Contact us'),
("privacy",'Privacy policy'),("courses/tax-returns-tra-idras",None),("courses/financial-statements-excel",None),
("courses/tra-tax-position-analysis",None),("courses/tra-audit-investigation-response",None),("templates",'Templates & downloads'),("feedback",'Training feedback page')]
NAV=["Home","Courses","Timetable","Templates","Tools","My Payments","Feedback","Pages","My account","Sign In"]
def clean(t):
    L=t.split('\n')
    L=L[1:] if L else L                      # tab title line
    i=0
    while i<len(L) and (L[i] in NAV or L[i].startswith('Sinnovate Institute')): i+=1
    L=L[i:]
    for k,l in enumerate(L):                 # footer
        if l.startswith('Join Our WhatsApp Community'): L=L[:k]; break
    return '\n'.join(L).strip()
out=["SINNOVATE INSTITUTE WEBSITE (svt.ac.tz) - FULL TEXT OF EVERY PUBLIC PAGE",
"Collected: "+datetime.date.today().isoformat()+" from https://svt.ac.tz (rendered pages) and the site's public database.",
"Sinnovate Institute is operated by ISMAIL OREST MARIJANI T/A SINNOVATE CHARTERED ACCOUNTANTS. Phone/WhatsApp +255 743 640 640, email info@svt.ac.tz. Website pages below; each starts with its URL.",""]
for path,title in PAGES:
    f=RAW+'/dom_'+path.replace('/','_')+'.txt'
    if not os.path.exists(f): continue
    t=open(f).read(); name=title or t.split('\n')[0].split(' | ')[0]
    out+=["","=================================================================","PAGE: https://svt.ac.tz/"+path+"   ("+name+")","=================================================================",clean(t)]
# database rows (everything the public site can read), as plain text
db=json.load(open(HERE+'/raw/supabase_public.json'))
SKIP=re.compile(r'(^id$|_id$|_url$|_at$|^installment|created|updated|sort|display_order|is_|thumbnail|banner)')
def dump(row):
    L=[]
    for k,v in row.items():
        if v in (None,'',[]) or SKIP.search(k): continue
        if k.endswith('_cents'): v=f"{v/100:,.0f}"; k=k.replace('_cents','')
        if isinstance(v,list): v='; '.join(map(str,v))
        L.append(f"{k.replace('_',' ')}: {str(v).replace(chr(13),'').strip()}")
    return '\n'.join(L)
out+=["","=================================================================","SITE DATABASE (public): UPCOMING SESSIONS / TIMETABLE (session_date is the class start date)","================================================================="]
for r in db['sessions_public']:
    r=dict(r); out+=[dump(r),'---']
out+=["","=================================================================","SITE DATABASE (public): COURSE RECORDS (fees in the stated currency)","================================================================="]
for r in db['courses']: out+=[dump(r),'---']
open(HERE+'/knowledge/svt-site.txt','w').write('\n'.join(out)+'\n')
print(len('\n'.join(out)))
