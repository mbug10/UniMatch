"""Run from project root with Python 3; starts isolated server and exercises HTTP forms."""
import datetime, urllib.request, urllib.parse, urllib.error, http.cookiejar, subprocess, time, tempfile, pathlib, shutil, re, os, sys
root=pathlib.Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory() as tmp:
    dst=pathlib.Path(tmp)
    for d in ('src','web','bin'): shutil.copytree(root/d,dst/d)
    proc=subprocess.Popen(['java','-jar',str(root/'UniMatch.jar'),'18766'],cwd=dst,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,env={**os.environ,'UNIMATCH_SIMULATE':'0'})
    base='http://127.0.0.1:18766'
    def client():return urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def req(c,path='/',data=None,expected=200,headers={}):
        try:
            r=c.open(urllib.request.Request(base+path, None if data is None else urllib.parse.urlencode(data).encode(),headers),timeout=15)
            status=r.status; body=r.read().decode()
        except urllib.error.HTTPError as e: status=e.code;body=e.read().decode()
        assert status==expected,(status,expected,body[:200]);return body
    def post(c,action,fields=None,expected=200):
        data={'action':action,**(fields or {})}
        if action not in ('login','lookup','activate'):
            token=re.search(r"name='csrf' value='([^']+)'",req(c)).group(1);data['csrf']=token
        return req(c,'/action',data,expected)
    def check(name,claim):assert claim,name; print('PASS',name,flush=True)
    try:
        a=client();future=(datetime.date.today()+datetime.timedelta(days=14)).isoformat()
        for i in range(60):
            try:req(a);break
            except (OSError,urllib.error.URLError):time.sleep(.35)
        else:raise RuntimeError('Server failed to start')
        check('sign-in form asks for university account','University ID or email' in req(a))
        check('sign-in warns against real passwords','Never enter your real university password' in req(a))
        # Account creation: the registrar's record is found first, then the student adds a password and a profile.
        new=client();find=req(new,'/signup');key=re.search(r"name='record' value='([^']+)'",find).group(1);uid=re.search(r"id='uid' value='(U\d+)' readonly",find).group(1)
        record=post(new,'lookup',{'record':key,'name':'Maha'})
        check('registrar record found by university ID','We found you, Maha' in record and uid in record and 3<=record.count('<li><b>')<=5 and 'CSIS330-01' in record)
        short=post(new,'activate',{'record':key,'password':'short'},400)
        check('short password rejected and record kept','at least 8 characters' in short and uid in short)
        made=post(new,'activate',{'record':key,'password':'made-up-99'})
        check('account starts with the registered classes',f"already had your {record.count('<li><b>')} classes" in made and 'CSIS330-01' in made and 'What can you do?' in made and 'Academic' in made)
        steps=[post(new,'setup',{'step':'1','skills':'cpp,sql'}),post(new,'setup',{'step':'2','strengths':'organizing,problem solving'}),post(new,'setup',{'step':'3','projects':'3-5','past':'Built a club website'}),post(new,'setup',{'step':'4','slots':'sun','hours':'5-8'})]
        check('profile setup asks five questions',all(q in h for q,h in zip(('How are you in a team?','Have you done projects before?','When are you free?','How do you like to work?'),steps)) and 'step 5 of 5' in steps[3])
        check('setup refuses an answer outside the options','valid projects' in post(new,'setup',{'step':'3','projects':'lots'},400))
        ready=post(new,'setup',{'step':'5','role':'developer','pref':'remote','bio':'Hello <b>'})
        check('new student sees ranked matches','Your profile is ready' in ready and '85%' in ready and '4 places open' in ready)
        check('registrar record cannot be used twice','Here is a new ID' in post(client(),'activate',{'record':key,'password':'made-up-99'},400))
        check('new account signs in again','Find your team, Maha' in post(client(),'login',{'account':uid,'password':'made-up-99'}))
        mine=req(new,'/?page=profile')
        check('profile keeps strengths, projects and hours',all(x in mine for x in ("value='organizing' checked","value='problem solving' checked","value='3-5' selected","value='5-8' selected",'Built a club website')))
        majors=set();shared=True
        for i in range(10):
            rec=req(client(),'/signup');k=re.search(r"name='record' value='([^']+)'",rec).group(1);c=client();rec=post(c,'lookup',{'record':k,'name':'T'})
            majors.add(re.search(r'<dt>Major</dt><dd>([^<]+)',rec).group(1));shared&='CSIS330-01' in rec
        check('new records get varied majors, all share CSIS330-01',len(majors)>1 and shared)
        page=req(new,'/?page=team&team=1')
        check('team page explains the score','Why this team fits you' in page and 'You have everything they need: C++ and SQL.' in page and 'They also meet on Tuesday.' in page and '15 of 30 points' in page)
        check('team page lists members and gaps',all(x in page for x in ('Omar','Yousef','Information Systems','covered by Yousef','still needed','Leading a team','Team projects: 6 or more','Past project:</b> Led a five-person')))
        check('typed text is shown safely','Hello &lt;b&gt;' in req(new,'/?page=profile'))
        bad=post(a,'login',{'account':'U1005','password':'bad'},400)
        check('wrong password rejected and ID kept','Incorrect university ID or password' in bad and "value='U1005'" in bad)
        first=post(a,'login',{'account':'U1005','password':'demo1234'})
        first+=req(a,'/?page=profile');check('first sign-in creates profile from university record','Welcome, Layla' in first and 'u1005@uni.example' in first and 'CSIS330-01 Software Engineering' in first and 'CSIS405-01 Computer Networks' in first)
        check('official name cannot be edited',"name='name'" not in first)
        mail=client();check('email sign-in works','Find your team, Omar' in post(mail,'login',{'account':'U1002@UNI.example','password':'demo1234'}))
        post(a,'profile',{'skills':'cpp','slots':'sun','role':'developer','pref':'remote'})
        check('weighted partial match 65%','65%' in req(a))
        check('edit profile','Profile saved' in post(a,'profile',{'skills':'cpp,sql','slots':'sun,tue','role':'developer','pref':'remote'}))
        d=req(a);check('full match 100% with four factors','100%' in d and all(x in d for x in ('Skills <b>40/40','Schedule <b>30/30','Role <b>20/20','Work style <b>10/10')))
        check('switching class changes the teams shown',(lambda n,o:'Network Monitor' in n and 'Software Project' not in n and 'Software Project' in o and 'Network Monitor' not in o)(post(a,'class',{'class':'CSIS405-01'}),post(a,'class',{'class':'CSIS330-01'})))
        check('cannot switch to an unregistered class','not registered in that class' in post(a,'class',{'class':'CSIS330-02'},400))
        check('cannot create a team in an unregistered class','not registered in that class' in post(a,'create',{'class':'MATH203-02','title':'X','description':'X','role':'x','pref':'x','capacity':'3'},400))
        check('unauthorized admin access','Administrator access required' in req(a,'/?page=admin',expected=400))
        check('join request persisted','Request submitted (pending)' in post(a,'join',{'team':'1'}))
        check('duplicate join blocked','Request already exists' in post(a,'join',{'team':'1'},400))
        own=re.search(r"name='request' value='(\d+)'",req(a,'/?page=requests')).group(1)
        check('request cancelled','Request cancelled' in post(a,'cancel',{'request':own}))
        check('cancelled request can be sent again','Request again' in req(a) and 'Request submitted (pending)' in post(a,'join',{'team':'1'}))
        check('workspace access blocked before approval','not available' in req(a,'/?page=workspace&team=1',expected=400))
        other=client();post(other,'login',{'account':'U1003','password':'demo1234'})
        check('other section sees only its own teams','Clinic Booking' in req(other) and 'Software Project' not in req(other))
        check('cross-section join denied','not eligible' in post(other,'join',{'team':'1'},400))
        check('section stays blocked after trying to switch into it','not registered' in post(other,'class',{'class':'CSIS330-01'},400) and 'not eligible' in post(other,'join',{'team':'1'},400))
        check('team page hidden from other sections','not in one of your classes' in req(other,'/?page=team&team=1',expected=400))
        noor=client();post(noor,'login',{'account':'U1004','password':'demo1234'})
        check('other course sees only its own teams','Network Monitor' in req(noor) and 'Software Project' not in req(noor))
        check('class with no teams shows the empty state','No eligible teams' in post(noor,'class',{'class':'MATH203-01'}))
        check('cross-course join denied','not eligible' in post(noor,'join',{'team':'1'},400))
        leader=client();post(leader,'login',{'account':'U1002','password':'demo1234'})
        check('leader notified','requested to join' in req(leader,'/?page=notifications'))
        w=req(leader,'/?page=workspace&team=1');rid=re.search(r"U1005.*?name='request' value='(\d+)'",w,re.S).group(1)
        order=[w.index(n) for n in ('· U1005 · <a','Best match','· U1007 · <a','· U1008 · <a')]
        check('applicants ranked by match score',order==sorted(order) and '100%' in w)
        check('student cannot approve own request','Only this team' in post(a,'approve',{'request':rid},400))
        post(a,'class',{'class':'CSIS405-01'})
        check('leader sees applicant university ID','U1005' in w)
        state=req(a,'/live').split('\n');check('live state is stable when nothing changes',req(a,'/live').split('\n')==state)
        check('leader accepts request','Request accepted' in post(leader,'approve',{'request':rid}))
        check('member workspace accessible','Team members' in req(a,'/?page=workspace&team=1'))
        now=req(a,'/live').split('\n');check('live state changes when a request is accepted',now[0]!=state[0] and int(now[1])>int(state[1]) and 'was accepted' in now[2])
        check('accepted request links to the workspace','/?page=workspace&team=1' in req(a,'/?page=requests'))
        check('live updates need sign-in',req(client(),'/live',expected=401)=='')
        check('student notified of approval','was accepted' in req(a,'/?page=notifications'))
        check('notifications marked read','New</span>' not in post(a,'read'))
        assignee=re.search(r"<option value='(\d+)'>Layla",req(leader,'/?page=workspace&team=1')).group(1)
        check('past deadline rejected','cannot be in the past' in post(leader,'task',{'team':'1','title':'Too late','due':'2020-01-01','assignee':assignee},400))
        check('invalid deadline rejected','Invalid deadline' in post(leader,'task',{'team':'1','title':'Bad','due':'2027-02-31','assignee':assignee},400))
        check('member cannot assign tasks','Only the leader' in post(a,'task',{'team':'1','title':'Nope','due':future,'assignee':assignee},400))
        check('leader assigns task and deadline','Task assigned' in post(leader,'task',{'team':'1','title':'Write report','due':future,'assignee':assignee}))
        taskid=re.search(r"name='task' value='(\d+)'",req(a,'/?page=workspace&team=1')).group(1)
        check('assigned member notified','New task: Write report' in req(a,'/?page=notifications'))
        check('member updates task','Task updated' in post(a,'taskstatus',{'task':taskid,'status':'Done'}))
        check('task status persisted',re.search(r"Write report</h3><p class='muted'>Due [^<]* · <span class='task ok'>Done",req(leader,'/?page=workspace&team=1')))
        check('student creates team','Team created' in post(a,'create',{'class':'CSIS330-01','title':'Team Two','description':'New project','skills':'cpp','slots':'sun','role':'developer','pref':'remote','capacity':'2'}))
        check('team capacity limits enforced',all('between 2 and 10' in post(a,'create',{'class':'CSIS330-01','title':'X','description':'X','role':'x','pref':'x','capacity':n},400) for n in ('1','11')))
        two=re.search(r"Team Two</h3>.*?team=(\d+)'",req(a,'/?page=teams'),re.S).group(1)
        alya=client();post(alya,'login',{'account':'U1001','password':'demo1234'})
        check('created team discoverable','Team Two' in req(alya))
        post(alya,'join',{'team':two})
        rid2=re.search(r"name='request' value='(\d+)'",req(a,f'/?page=workspace&team={two}')).group(1)
        check('leader rejects request','Request rejected' in post(a,'reject',{'request':rid2}))
        check('rejected request visible','rejected' in req(alya,'/?page=requests'))
        check('student notified of rejection','was rejected' in req(alya,'/?page=notifications'))
        check('rejected request can be sent again','Request submitted (pending)' in post(alya,'join',{'team':two}))
        omar=client();post(omar,'login',{'account':'U1002','password':'demo1234'});post(omar,'join',{'team':two})
        ids=re.findall(r"name='request' value='(\d+)'",req(a,f'/?page=workspace&team={two}'));ids=sorted(set(ids),key=int)
        check('last place can be filled','Request accepted' in post(a,'approve',{'request':ids[-1]}))
        check('full team cannot accept more','Team is full' in post(a,'approve',{'request':ids[0]},400))
        check('full team is not listed',"'>Team Two</a></h3>" not in req(alya))
        cancelled=client();k=re.search(r"name='record' value='([^']+)'",req(cancelled,'/signup')).group(1);post(cancelled,'lookup',{'record':k,'name':'Cy'});post(cancelled,'activate',{'record':k,'password':'made-up-99'});post(cancelled,'join',{'team':'1'});gid=re.search(r"name='request' value='(\d+)'",req(cancelled,'/?page=requests')).group(1);post(cancelled,'cancel',{'request':gid})
        check('cancelled request cannot be accepted','no longer pending' in post(leader,'approve',{'request':gid},400))
        check('invalid form token blocked','sign in again' in req(leader,'/action',{'action':'read','csrf':'wrong'},400))
        admin=client();check('administrator opens on the admin page','Manage users' in post(admin,'login',{'account':'ADMIN','password':'admin1234'}))
        check('admin page','Manage users' in req(admin,'/?page=admin'))
        check('admin archives team','Team status updated' in post(admin,'toggleteam',{'team':two}))
        check('archived team hidden','Team Two' not in req(omar,'/?page=teams'))
        check('admin restores team','Team status updated' in post(admin,'toggleteam',{'team':two}) and 'Team Two' in req(omar,'/?page=teams'))
        check('admin disables user','User status updated' in post(admin,'toggleuser',{'user':assignee}))
        check('disabled session revoked','Sign in with university account' in req(a))
        check('disabled account cannot sign in','disabled' in post(client(),'login',{'account':'U1005','password':'demo1234'},400))
        post(admin,'toggleuser',{'user':assignee});again=post(client(),'login',{'account':'U1005','password':'demo1234'})
        check('enabled account signs in to its existing profile','Find your team, Layla' in again)
        check('logout','Sign in with university account' in post(alya,'logout'))
        # Restart server in same directory to verify durable SQLite state.
        proc.terminate();proc.wait(timeout=10)
        proc=subprocess.Popen(['java','-jar',str(root/'UniMatch.jar'),'18766'],cwd=dst,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,env={**os.environ,'UNIMATCH_SIMULATE':'0'})
        for i in range(60):
            try:req(leader);break
            except (OSError,urllib.error.URLError):time.sleep(.35)
        post(leader,'login',{'account':'U1002','password':'demo1234'})
        check('data survives server restart','Write report' in req(leader,'/?page=workspace&team=1'))
        # Device detection: the same address serves a different layout to phones.
        agents={'iPhone':('Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1','phone'),
                'Android phone':('Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/140.0 Mobile Safari/537.36','phone'),
                'Android tablet':('Mozilla/5.0 (Linux; Android 15; SM-X700) AppleWebKit/537.36 Chrome/140.0 Safari/537.36','desktop'),
                'Windows PC':('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/140.0 Safari/537.36','desktop')}
        for name,(agent,layout) in agents.items():
            page=req(client(),headers={'User-Agent':agent});check(f'{name} gets {layout} layout',f"data-layout='{layout}'" in page and f"<b id='device-name'>{name}</b>" in page)
        check('no guest option','Try it as a guest' not in req(client()) and 'sign in again' in req(client(),'/action',{'action':'guest'},400))
        check('other-site address refused locally','Use localhost' in req(client(),headers={'Host':'example.com'},expected=403))
        proc.terminate();proc.wait(timeout=10)
        # Hosted mode: outside addresses work, and the published sample passwords do not.
        (dst/'data'/'unimatch.db').unlink()
        proc=subprocess.Popen(['java','-jar',str(root/'UniMatch.jar')],cwd=dst,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,env={**os.environ,'UNIMATCH_SIMULATE':'0','UNIMATCH_PUBLIC':'1','PORT':'18766','DEMO_PASSWORD':'hosted-demo-1','ADMIN_PASSWORD':'hosted-admin-1'})
        outside={'Host':'unimatch.example.com','Origin':'https://unimatch.example.com','X-Forwarded-Proto':'https'}
        for i in range(60):
            try:hosted=req(client(),headers=outside);break
            except (OSError,urllib.error.URLError):time.sleep(.35)
        check('hosted site accepts its public address','Create account' in hosted)
        check('hosted site hides sample logins','demo1234' not in hosted and 'admin1234' not in hosted)
        check('hosted site refuses published passwords',all('Incorrect university ID' in post(client(),'login',{'account':n,'password':w},400) for n,w in (('U1002','demo1234'),('ADMIN','admin1234'))))
        check('hosted site accepts private passwords','Find your team, Omar' in post(client(),'login',{'account':'U1002','password':'hosted-demo-1'}))
        raw=client();raw.open(urllib.request.Request(base+'/action',b'action=login&account=U1002&password=hosted-demo-1',outside))
        check('hosted cookie is HTTPS-only',all(k.secure for h in raw.handlers if isinstance(h,urllib.request.HTTPCookieProcessor) for k in h.cookiejar))
        check('other sites cannot post forms','Cross-site request rejected' in req(client(),'/action',{'action':'login'},400,{**outside,'Origin':'https://evil.example'}))
        # Simulated classmates: sample leaders answer requests, and a new team hears from classmates.
        proc.terminate();proc.wait(timeout=10);(dst/'data'/'unimatch.db').unlink()
        proc=subprocess.Popen(['java','-jar',str(root/'UniMatch.jar'),'18766'],cwd=dst,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,env={**os.environ,'UNIMATCH_SIM_SECONDS':'1'})
        for i in range(60):
            try:req(client());break
            except (OSError,urllib.error.URLError):time.sleep(.35)
        def account(name):
            c=client();k=re.search(r"name='record' value='([^']+)'",req(c,'/signup')).group(1);post(c,'lookup',{'record':k,'name':name});post(c,'activate',{'record':k,'password':'made-up-99'})
            for step,fields in ((1,{'skills':'cpp,sql'}),(2,{'strengths':'organizing'}),(3,{'projects':'1-2','past':''}),(4,{'slots':'sun,tue','hours':'5-8'}),(5,{'role':'developer','pref':'remote','bio':''})):post(c,'setup',{'step':str(step),**fields})
            return c
        def wait(c,path,text,seconds=8):
            end=time.time()+seconds
            while time.time()<end:
                page=req(c,path)
                if text in page:return page
                time.sleep(.3)
            return req(c,path)
        sim=account('Sami')
        sent=post(sim,'join',{'team':'1'})
        check('request to a sample team says the leader answers soon','usually answers within a few seconds' in sent and 'pending' in sent)
        check('sample leader accepts after a few seconds','accepted' in wait(sim,'/?page=requests','accepted'))
        check('acceptance arrives as a notification',"You&#39;re in! Omar accepted your request for Software Project" in req(sim,'/?page=notifications'))
        check('accepted team appears in My teams','Software Project' in req(sim,'/?page=teams'))
        check('team card shows the new member','3 of 6 members' in req(sim,'/?page=team&team=1') and 'Sami' in req(sim,'/?page=team&team=1'))
        omar=client();post(omar,'login',{'account':'U1002','password':'demo1234'});second=account('Tala')
        check('signed-in leader is never answered for','usually answers' not in post(second,'join',{'team':'1'}))
        time.sleep(2.5);check('request waits for the real leader','pending' in req(second,'/?page=requests'))
        post(omar,'logout');check('when the real leader signs out, waiting requests are answered','accepted' in wait(second,'/?page=requests','accepted'))
        made=post(sim,'create',{'class':'CSIS330-01','title':'Study Buddy','description':'Match study partners','skills':'cpp,sql','slots':'sun,tue','role':'developer','pref':'remote','capacity':'4'})
        check('new team says classmates will ask to join','will start asking to join' in made)
        tid=re.search(r'Study Buddy',made) and re.search(r"name='team' value='(\d+)'|team=(\d+)",made)
        alerts=wait(sim,'/?page=notifications','requested to join Study Buddy')
        check('leader is notified of a classmate request','requested to join Study Buddy' in alerts)
        mine=wait(sim,'/?page=teams','Study Buddy');wid=re.search(r"page=workspace&team=(\d+)'>Open workspace</a></div></div>(?!.*Study Buddy)",mine)
        wid=re.findall(r"<h3>([^<]+)</h3>.*?page=workspace&team=(\d+)",mine);wid=[t for n,t in wid if n=='Study Buddy'][0]
        time.sleep(2.5);ws=req(sim,f'/?page=workspace&team={wid}');rids=re.findall(r"name='request' value='(\d+)'",ws)
        check('two classmates apply, ranked',len(set(rids))==2 and ws.count('Past project') + ws.count('Team projects')>=2)
        alerts=req(sim,'/?page=notifications')
        check('leader notification offers Accept, Reject and View profile',all(x in alerts for x in ("name='action' value='approve'","name='action' value='reject'",f"page=student&request={rids[0]}'>View profile")))
        prof=req(sim,f'/?page=student&request={rids[0]}')
        check('applicant profile shows fit and answers','Fit with Study Buddy' in prof and 'Compatibility with Study Buddy' in prof and 'Team projects:' in prof)
        check('only the team leader can open an applicant profile','leader can see this profile' in req(second,f'/?page=student&request={rids[0]}',expected=400))
        back=post(sim,'approve',{'request':rids[0],'back':'notifications'})
        check('accepting from a notification stays on notifications','Request accepted.' in back and "<span class='status'>Accepted</span>" in back)
        check('accepted student gets a View team button',"page=team&team=1'>View team</a>" in req(sim,'/?page=notifications'))
        check('accepting a classmate updates the team card','2 of 4 members' in req(sim,f'/?page=team&team={wid}'))
        post(sim,'reject',{'request':rids[-1],'back':'student'})
        check('rejecting a classmate leaves the team unchanged','2 of 4 members' in req(sim,f'/?page=team&team={wid}') and len(set(re.findall(r"name='request' value='(\d+)'",req(sim,f'/?page=workspace&team={wid}'))))==0)
        print('ALL HTTP WORKFLOW TESTS PASSED',flush=True)
    finally:
        if proc.poll() is None:proc.terminate()
        try:out=proc.communicate(timeout=5)[0]
        except subprocess.TimeoutExpired:proc.kill();out=proc.communicate()[0]
        print('Server output:',out,flush=True)
