#!/usr/bin/env python3
"""Builds knowledge/svt-site.txt: the FULL text of every public page of svt.ac.tz (rendered by headless
Chrome) as plain text. No selection, no fields.
A059: the snapshot must contain NO session dates. The timetable page and the "SITE DATABASE" sections
(upcoming sessions / course records) are deliberately NOT written: session dates come only from the live
`sessions_public` data that the app downloads (see Timetable.kt); course records also come live (courses table).
The app strips them again when loading, but they must not be published in the first place."""
import re,html,json,datetime,subprocess,os,sys
HERE=os.path.dirname(os.path.abspath(__file__)); RAW=HERE+'/raw/dom'
PAGES=[("",'Home page'),("courses",'Courses list'),("about",'About us'),("contact",'Contact us'),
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
"Collected from https://svt.ac.tz (rendered pages). This text has NO session dates and no course/fee database rows: session dates and course records come only from the live copy.",
"Sinnovate Institute is operated by ISMAIL OREST MARIJANI T/A SINNOVATE CHARTERED ACCOUNTANTS. Phone/WhatsApp +255 743 640 640, email info@svt.ac.tz. Website pages below; each starts with its URL.",""]
for path,title in PAGES:
    f=RAW+'/dom_'+path.replace('/','_')+'.txt'
    if not os.path.exists(f): continue
    t=open(f).read(); name=title or t.split('\n')[0].split(' | ')[0]
    out+=["","=================================================================","PAGE: https://svt.ac.tz/"+path+"   ("+name+")","=================================================================",clean(t)]
# A059: no database rows and no timetable here (live data only)
_txt='\n'.join(out)
assert not re.search(r'(?im)^\s*\d{1,2} (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* \d{4}\s*$',_txt), 'session date found in snapshot'
assert not re.search(r'(?im)^session[ _]date\s*:',_txt), 'session date record found in snapshot'
open(HERE+'/knowledge/svt-site.txt','w').write('\n'.join(out)+'\n')
print(len('\n'.join(out)))
