import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.util.*;

public class UniMatch {
 static final Path ROOT=Path.of("").toAbsolutePath();
 static final String ENGINE=ROOT.resolve("bin").resolve(System.getProperty("os.name").toLowerCase().contains("win")?"engine.exe":"engine").toString();
 static final String DB=ROOT.resolve("data/unimatch.db").toString();
 static final SecureRandom RANDOM=new SecureRandom();
 static final Map<String,Integer> sessions=new java.util.concurrent.ConcurrentHashMap<>();
 // Public mode (UNIMATCH_PUBLIC=1) is for a hosted server: it accepts outside visitors and hides the sample logins.
 static final boolean PUBLIC="1".equals(System.getenv("UNIMATCH_PUBLIC"));
 static final int MAX_GUESTS=500;
 static final Object WRITE=new Object();
 static final String[] P={"course","section","skills","slots","role","pref"};
 static Process engine;static BufferedReader engineOut;static Writer engineIn;
 // One engine process stays open for the life of the server. Starting one per query is too slow for a small host.
 static synchronized List<String> ask(String request)throws Exception{
  if(engine==null||!engine.isAlive()){
   engine=new ProcessBuilder(ENGINE,"serve",DB).redirectError(ProcessBuilder.Redirect.INHERIT).start();
   engineOut=new BufferedReader(new InputStreamReader(engine.getInputStream(),StandardCharsets.UTF_8));engineIn=new OutputStreamWriter(engine.getOutputStream(),StandardCharsets.UTF_8);
  }
  try{
   engineIn.write(request+"\n");engineIn.flush();List<String> out=new ArrayList<>();
   for(String line;(line=engineOut.readLine())!=null;){if(line.equals("OK"))return out;if(line.startsWith("ERR "))throw new IllegalStateException("Database or matching error: "+line.substring(4));out.add(line);}
   throw new IOException("The C++ engine stopped unexpectedly.");
  }catch(IOException e){engine.destroy();engine=null;throw e;}
 }
 static String hex(String s){return HexFormat.of().formatHex(s.getBytes(StandardCharsets.UTF_8));}
 static List<String> sql(String s)throws Exception{return ask("sql "+hex(s));}
 static List<String[]> rows(String q)throws Exception{
  List<String[]> out=new ArrayList<>();
  for(String line:sql(q)){if(line.isEmpty())continue;String[] a=line.split("\t",-1);for(int i=0;i<a.length;i++)a[i]=new String(HexFormat.of().parseHex(a[i]),StandardCharsets.UTF_8);out.add(a);}return out;
 }
 static String[] one(String q)throws Exception{var r=rows(q);return r.isEmpty()?null:r.get(0);}
 static String lit(String s){return "CAST(X'"+hex(s)+"' AS TEXT)";}
 static int num(String s){try{return Integer.parseInt(s);}catch(Exception e){throw new IllegalArgumentException("Invalid number.");}}
 static int count(String q)throws Exception{return num(one(q)[0]);}
 static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
 static String tok(){byte[] b=new byte[32];RANDOM.nextBytes(b);return HexFormat.of().formatHex(b);}
 static String hash(String pass,String salt)throws Exception{
  byte[] v=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pass.toCharArray(),HexFormat.of().parseHex(salt),120000,256)).getEncoded();return salt+":"+HexFormat.of().formatHex(v);
 }
 static String password(String p)throws Exception{return hash(p,tok());}
 static boolean valid(String p,String h)throws Exception{return MessageDigest.isEqual(hash(p,h.split(":")[0]).getBytes(StandardCharsets.UTF_8),h.getBytes(StandardCharsets.UTF_8));}
 static String[] user(int id)throws Exception{return one("SELECT id,username,name,course,section,skills,slots,role,pref,admin,active FROM users WHERE id="+id);}
 static String[] team(int id)throws Exception{return one("SELECT id,title,description,course,section,skills,slots,role,pref,leader,capacity,active FROM teams WHERE id="+id);}
 static boolean member(int u,int t)throws Exception{return count("SELECT count(*) FROM members WHERE team="+t+" AND student="+u)>0;}
 static double[] score(String[] u,String[] t)throws Exception{
  StringBuilder request=new StringBuilder("score");for(int i=3;i<=8;i++)request.append(' ').append(hex(u[i]));for(int i=3;i<=8;i++)request.append(' ').append(hex(t[i]));
  String out=ask(request.toString()).get(0);if(out.equals("-1"))return null;return Arrays.stream(out.split(" ")).mapToDouble(Double::parseDouble).toArray();
 }
 static boolean reopenable(String status){return status.equals("cancelled")||status.equals("rejected");}
 static boolean isAdmin(String[] u){return u[9].equals("1");}
 static void require(boolean ok,String msg){if(!ok)throw new IllegalArgumentException(msg);}
 static String val(Map<String,String> f,String k){return f.getOrDefault(k,"").trim();}
 static String field(Map<String,String> f,String k,int max){String x=val(f,k);require(!x.isBlank()&&x.length()<=max,"Please enter a valid "+k+".");return x;}
 static String optional(Map<String,String> f,String k,int max){String x=val(f,k);require(x.length()<=max,k+" is too long.");return x;}
 static void notifyUser(int uid,String message)throws Exception{sql("INSERT INTO notifications(student,message) VALUES("+uid+","+lit(message)+")");}

 // --- Simulated university system (uni_ tables). It owns identity and class registration; UniMatch only reads it.
 static String values(String... v){return String.join(",",Arrays.stream(v).map(UniMatch::lit).toList());}
 static String uniAccount(String uid,String name,String hashedPassword,boolean staff){return "INSERT INTO uni_accounts(uid,email,name,password,staff) VALUES("+values(uid,uid.toLowerCase(Locale.ROOT)+"@uni.example",name,hashedPassword)+","+(staff?1:0)+");";}
 static String enroll(String uid,String... classes){StringBuilder q=new StringBuilder();for(String c:classes)q.append("INSERT INTO uni_enrollments VALUES("+values(uid,c.split("-")[0],c.split("-")[1])+");");return q.toString();}
 static List<String[]> classes(String uid)throws Exception{return rows("SELECT e.course,e.section,c.title FROM uni_enrollments e JOIN uni_courses c ON c.course=e.course AND c.section=e.section WHERE e.uid="+lit(uid)+" ORDER BY e.rowid");}
 // The student as seen in one class, or null if the university has no registration for them there.
 static String[] inClass(String[] u,String course,String section)throws Exception{
  if(count("SELECT count(*) FROM uni_enrollments WHERE uid="+lit(u[1])+" AND course="+lit(course)+" AND section="+lit(section))==0)return null;
  String[] v=u.clone();v[3]=course;v[4]=section;return v;
 }
 static double[] eligible(String[] u,String[] t)throws Exception{String[] v=inClass(u,t[3],t[4]);return v==null?null:score(v,t);}
 // --- UniMatch profiles: skills and preferences, linked to the university account by its ID.
 static String addUser(String uid,String name,String classCode,String skills,String slots,String role,String pref,boolean admin){
  String[] c=classCode.split("-");return "INSERT INTO users(username,name,course,section,skills,slots,role,pref,admin) VALUES("+values(uid,name,c[0],c[1],skills,slots,role,pref)+","+(admin?1:0)+");";
 }
 // Runs at every sign-in: creates the profile the first time, then keeps name and current class in step with the university.
 static boolean sync(String uid,String name,boolean staff)throws Exception{
  synchronized(WRITE){
   var list=classes(uid);require(staff||!list.isEmpty(),"The university has no registered classes for this account.");String first=staff?"ADMIN-00":list.get(0)[0]+"-"+list.get(0)[1];
   String[] row=one("SELECT id,course,section FROM users WHERE username="+lit(uid));
   if(row==null){sql(addUser(uid,name,first,"","","developer","remote",staff));return true;}
   boolean current=staff||list.stream().anyMatch(c->c[0].equals(row[1])&&c[1].equals(row[2]));
   sql("UPDATE users SET name="+lit(name)+(current?"":",course="+lit(first.split("-")[0])+",section="+lit(first.split("-")[1]))+" WHERE id="+row[0]);return false;
  }
 }
 // Sample-account passwords: the documented ones locally; on a public server, from the host's settings or random.
 static String secret(String variable,String local){
  if(!PUBLIC)return local;String v=System.getenv(variable);if(v!=null&&v.length()>=8)return v;
  v=tok().substring(0,12);System.out.println(variable+" is not set (8+ characters). Using a random one for this run: "+v);return v;
 }
 // --- Sample data for the demonstration. All people are invented.
 static String person(String uid,String name,String hashed,String classes,String skills,String slots,String role,String pref){
  String[] c=classes.split(" ");return uniAccount(uid,name,hashed,false)+enroll(uid,c)+addUser(uid,name,c[0],skills,slots,role,pref,false);
 }
 static String idOf(String uid){return "(SELECT id FROM users WHERE username='"+uid+"')";}
 // The first uid is the leader; the rest are members.
 static String sampleTeam(String title,String description,String classCode,String skills,String slots,String role,String pref,int capacity,String... uids){
  String[] c=classCode.split("-");StringBuilder q=new StringBuilder("INSERT INTO teams(title,description,course,section,skills,slots,role,pref,leader,capacity) VALUES("+values(title,description,c[0],c[1],skills,slots,role,pref)+","+idOf(uids[0])+","+capacity+");");
  for(String uid:uids)q.append("INSERT INTO members VALUES((SELECT max(id) FROM teams),"+idOf(uid)+");");return q.toString();
 }
 static String sampleTask(String title,int dueInDays,String uid,String status){return "INSERT INTO tasks(team,title,due,assignee,status) VALUES(1,"+values(title,java.time.LocalDate.now().plusDays(dueInDays).toString())+","+idOf(uid)+","+lit(status)+");";}
 static String sampleRequest(String uid,String name){return "INSERT INTO requests(team,student,status) VALUES(1,"+idOf(uid)+",'pending');INSERT INTO notifications(student,message) VALUES("+idOf("U1002")+","+lit(name+" requested to join Software Project")+");";}
 static void init()throws Exception{
  Files.createDirectories(ROOT.resolve("data"));
  if(count("SELECT count(*) FROM pragma_table_info('users') WHERE name='password'")>0){ // data from the version before university sign-in
   engine.destroy();engine.waitFor();engine=null;Files.move(Path.of(DB),Path.of(DB+".old"),StandardCopyOption.REPLACE_EXISTING);System.out.println("Older data was moved to data/unimatch.db.old.");
  }
  sql(Files.readString(ROOT.resolve("src/schema.sql")));
  if(count("SELECT count(*) FROM users")==0){
   String demo=password(secret("DEMO_PASSWORD","demo1234")),adminPass=password(secret("ADMIN_PASSWORD","admin1234"));
   StringBuilder q=new StringBuilder("BEGIN;");
   for(String c:new String[]{"CSIS330-01-Software Engineering","CSIS330-02-Software Engineering","CSIS320-01-Theory of Languages","CSIS405-01-Computer Networks","MATH203-01-Calculus III","MATH203-02-Calculus III"})q.append("INSERT INTO uni_courses VALUES("+values(c.split("-"))+");");
   q.append(person("U1001","Alya",demo,"CSIS330-01 CSIS320-01 MATH203-02","cpp,sql","sun,tue","developer","remote"));
   q.append(person("U1002","Omar",demo,"CSIS330-01 MATH203-02","figma","sun,tue","designer","remote"));
   q.append(person("U1003","Sara",demo,"CSIS330-02 CSIS320-01","cpp","sun,tue","developer","remote"));
   q.append(person("U1004","Noor",demo,"CSIS405-01 MATH203-01","cpp","sun,tue","developer","remote"));
   q.append(uniAccount("U1005","Layla",demo,false)+enroll("U1005","CSIS330-01","CSIS405-01")); // has never opened UniMatch: shows first sign-in
   q.append(person("U1006","Yousef",demo,"CSIS330-01 CSIS320-01","cpp,sql","sun,tue","developer","remote"));
   q.append(person("U1007","Dana",demo,"CSIS330-01 MATH203-02","sql","sun,wed","developer","remote"));
   q.append(person("U1008","Khaled",demo,"CSIS330-01 CSIS405-01","python","tue,thu","tester","on campus"));
   q.append(person("U1009","Hessa",demo,"CSIS330-01 CSIS320-01","python,sql","mon,wed","developer","on campus"));
   q.append(person("U1010","Reem",demo,"CSIS330-01 MATH203-02","java,figma","tue,thu","designer","on campus"));
   q.append(person("U1011","Faisal",demo,"CSIS330-01 CSIS320-01","figma,css","sun,tue","designer","remote"));
   q.append(person("U1012","Mariam",demo,"CSIS330-02 CSIS405-01","java,css","sun,thu","developer","on campus"));
   q.append(uniAccount("ADMIN","Administrator",adminPass,true)+addUser("ADMIN","Administrator","ADMIN-00","","","administrator","",true));
   q.append(sampleTeam("Software Project","Build a software engineering project together.","CSIS330-01","cpp,sql","sun,tue","developer","remote",6,"U1002","U1006"));
   q.append(sampleTeam("Campus Events App","One place for student club events and sign-ups.","CSIS330-01","python,sql","mon,wed","tester","on campus",4,"U1009"));
   q.append(sampleTeam("Study Buddy","Find someone to revise with before an exam.","CSIS330-01","java,sql","tue,thu","developer","on campus",4,"U1010"));
   q.append(sampleTeam("Library Seat Finder","See free library seats before you walk over.","CSIS330-01","figma,css","sun,tue","designer","remote",5,"U1011"));
   q.append(sampleTeam("Clinic Booking","Book a campus clinic appointment online.","CSIS330-02","java,css","sun,thu","tester","on campus",4,"U1012"));
   q.append(sampleTeam("Mini Compiler","Write a small language and its parser.","CSIS320-01","cpp,java","mon,wed","developer","on campus",3,"U1009"));
   q.append(sampleTeam("Calculus Project Group","Model a real problem with multivariable calculus.","MATH203-02","python","sun,tue","tester","remote",4,"U1010"));
   q.append(sampleTeam("Network Monitor","Show which campus access points are busy.","CSIS405-01","cpp,python","tue,thu","developer","remote",4,"U1012"));
   q.append(sampleTask("Write the requirements",0,"U1006","Done")+sampleTask("Design the database",2,"U1002","In progress")+sampleTask("Build the sign-in page",5,"U1006","To do"));
   q.append(sampleRequest("U1007","Dana")+sampleRequest("U1008","Khaled")+"COMMIT;");sql(q.toString());
  }
 }
 static String pick(String... options){return options[RANDOM.nextInt(options.length)];}
 // A guest is a temporary university account with registered classes and no usable password: one tap to try the app.
 static int guest()throws Exception{
  synchronized(WRITE){
   int n=count("SELECT count(*) FROM uni_accounts WHERE uid LIKE 'G%'")+1;require(n<=MAX_GUESTS,"The demo is full.");String uid="G"+(1000+n),name="Guest "+n;
   sql("BEGIN;"+uniAccount(uid,name,tok()+":"+tok(),false)+enroll(uid,"CSIS330-01","CSIS320-01","MATH203-02")+addUser(uid,name,"CSIS330-01",pick("cpp,sql","cpp","sql,java","figma,css","python,sql"),pick("sun,tue","sun","tue,thu","mon,wed"),pick("developer","designer","tester"),pick("remote","on campus"),false)+"COMMIT;");
   return num(one("SELECT id FROM users WHERE username="+lit(uid))[0]);
  }
 }
 static String startSession(HttpExchange x,String old,int uid){
  String s=tok();sessions.remove(old);sessions.put(s,uid);
  x.getResponseHeaders().add("Set-Cookie","UM="+s+"; Path=/; HttpOnly; SameSite=Strict"+("https".equals(x.getRequestHeaders().getFirst("X-Forwarded-Proto"))?"; Secure":""));return "/";
 }
 static Map<String,String> parse(String body){Map<String,String> m=new HashMap<>();for(String pair:body.split("&")){String[] kv=pair.split("=",2);if(kv.length==2)m.put(URLDecoder.decode(kv[0],StandardCharsets.UTF_8),URLDecoder.decode(kv[1],StandardCharsets.UTF_8));}return m;}
 static String cookie(HttpExchange x){String c=x.getRequestHeaders().getFirst("Cookie");if(c!=null)for(String a:c.split(";"))if(a.trim().startsWith("UM="))return a.trim().substring(3);return "";}
 static String input(String k,String label,String v,boolean required){return "<div><label for='"+k+"'>"+label+"</label><input id='"+k+"' name='"+k+"' value='"+esc(v)+"'"+(required?" required":"")+" maxlength='160'></div>";}
 static String hidden(String k,String v){return "<input type='hidden' name='"+k+"' value='"+esc(v)+"'>";}
 static String form(String act,String session,String inner){return "<form method='post' action='/action'>"+hidden("action",act)+hidden("csrf",session)+inner+"</form>";}
 static String btn(String label){return "<button>"+esc(label)+"</button>";}
 static String panel(String title,String body){return "<section class='profile'><h2>"+title+"</h2>"+body+"</section>";}
 // Which device is asking? Browsers say so in the User-Agent header. iPads claim to be Macs; app.js corrects those.
 record Device(String kind,String name){
  static Device of(String agent){
   String a=agent==null?"":agent;
   if(a.contains("iPhone")||a.contains("iPod"))return new Device("phone","iPhone");
   if(a.contains("iPad"))return new Device("tablet","iPad");
   if(a.contains("Android"))return a.contains("Mobile")?new Device("phone","Android phone"):new Device("tablet","Android tablet");
   if(a.contains("Mobile"))return new Device("phone","Phone");
   return new Device("desktop",a.contains("Windows")?"Windows PC":a.contains("Macintosh")?"Mac":a.contains("CrOS")?"Chromebook":a.contains("Linux")?"Linux PC":"Computer");
  }
  String layout(){return kind.equals("phone")?"phone":"desktop";}
 }
 static final ThreadLocal<Device> DEVICE=ThreadLocal.withInitial(()->Device.of(null));
 static String asset(String name)throws IOException{return "/"+name+"?v="+Files.getLastModifiedTime(ROOT.resolve("web").resolve(name)).toMillis();}
 static String head()throws IOException{return "<!doctype html><html lang='en' data-device='"+DEVICE.get().kind()+"' data-layout='"+DEVICE.get().layout()+"'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1, viewport-fit=cover'><meta name='theme-color' content='#172342'><title>UniMatch</title><link rel='stylesheet' href='"+asset("style.css")+"'><script defer src='"+asset("app.js")+"'></script></head><body>";}
 static String deviceLabel(){return "<span class='device'>Viewing on: <b id='device-name'>"+DEVICE.get().name()+"</b> · <span id='layout-name'>"+DEVICE.get().layout()+"</span> layout</span>";}
 static String brand(){return "<div class='brand'>Uni<span>Match.</span></div><small>Find your people.</small>";}
 static String notice(String msg,boolean error){return msg.isEmpty()?"":"<div class='notice "+(error?"error":"")+"' role='status'>"+esc(msg)+"</div>";}
 static String auth(String msg,boolean error,String typed)throws IOException{
  String guest=panel("Just looking?","<p class='muted'>Get a temporary student account that is already registered in three classes.</p>"+form("guest","",btn("Try it as a guest")));
  String signIn=panel("Sign in",notice(msg,error)+"<p class='muted'>Use your university ID or email. Your name and classes load from course registration.</p>"+form("login","",input("account","University ID or email",typed,true)+"<label for='password'>Password</label><input id='password' type='password' name='password' required maxlength='128'>"+btn("Sign in with university account"))+"<p class='demo-note'><b>Demo:</b> university accounts here are simulated. Never enter your real university password.</p>");
  String samples="<section class='profile'><h3>Sample university accounts</h3><p class='muted'>U1001 Alya · U1002 Omar (team leader) · U1003 Sara (other section) · U1004 Noor (other course) · U1005 Layla (first sign-in) · U1006 to U1012 other students. Password <b>demo1234</b>.</p><p class='muted'>Administrator: ADMIN / admin1234.</p></section>";
  return head()+"<div class='auth'>"+brand()+(PUBLIC?guest+signIn:signIn+guest+samples)+"<footer>"+deviceLabel()+"</footer></div></body></html>";
 }
 // A short fingerprint of what this person can see changing: their requests, requests to teams they lead, their teams' members
 // and tasks, the teams in the selected class, and notifications. app.js polls it and refreshes the page when it differs.
 static String[] live(String[] u)throws Exception{
  String id=u[0],mine="(SELECT team FROM members WHERE student="+id+")";
  String[] r=one("SELECT coalesce((SELECT group_concat(id||status) FROM requests WHERE student="+id+" OR team IN (SELECT id FROM teams WHERE leader="+id+")),'')||'/'||(SELECT count(*) FROM members WHERE team IN "+mine+")||'/'||coalesce((SELECT group_concat(id||status||assignee) FROM tasks WHERE team IN "+mine+"),'')||'/'||(SELECT count(*)||'.'||total(active) FROM teams WHERE course="+lit(u[3])+" AND section="+lit(u[4])+")||'/'||(SELECT count(*)||'.'||total(seen) FROM notifications WHERE student="+id+"),"
   +"coalesce((SELECT max(id) FROM notifications WHERE student="+id+" AND seen=0),0),coalesce((SELECT message FROM notifications WHERE student="+id+" AND seen=0 ORDER BY id DESC LIMIT 1),'')");
  return new String[]{Integer.toHexString(r[0].hashCode()),r[1],r[2]};
 }
 static String mainHead(String[] u,String page,String sid)throws Exception{
  String[] now=live(u);int n=count("SELECT count(*) FROM notifications WHERE student="+u[0]+" AND seen=0");
  StringBuilder b=new StringBuilder(head()+"<aside>"+brand()+"<nav>");
  // {page, words shown only in the sidebar, label, more sidebar words, icon path}
  String[][] links={{"discover","","Discover"," teams","M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5"},{"profile","My ","profile","","M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4 21c0-4 4-6 8-6s8 2 8 6"},{"requests","My ","requests","","M4 4h16v13H9l-5 4z"},{"teams","My ","teams","","M9 5a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM3 20c0-3 3-5 6-5s6 2 6 5M16 5a3 3 0 0 1 0 6M18 15c2 1 3 3 3 5"},{"notifications","","","","M6 10a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7M10 21h4"},{"admin","","Admin","istration","M12 3l8 3v6c0 5-4 8-8 9-4-1-8-4-8-9V6z"}};
  for(var a:links){
   if(a[0].equals("admin")&&!isAdmin(u))continue;boolean alerts=a[0].equals("notifications");
   b.append("<a"+(page.equals(a[0])?" class='active' aria-current='page'":"")+" href='/?page="+a[0]+"'><svg viewBox='0 0 24 24' aria-hidden='true'><path d='"+a[4]+"'/></svg><span class='label'>"+(alerts?"<span class='wide'>Notifications</span><span class='slim'>alerts</span>":"<span class='wide'>"+a[1]+"</span>"+a[2]+"<span class='wide'>"+a[3]+"</span>")+"</span>"+(alerts&&n>0?"<i class='count'>"+n+"</i>":"")+"</a>");
  }
  return b+"</nav><small>CSIS 330 · UniMatch</small>"+form("logout",sid,btn("Sign out"))+"</aside><main data-live='"+now[0]+"' data-note='"+now[1]+"'><div class='top'><b>Student workspace / "+esc(page.substring(0,1).toUpperCase()+page.substring(1))+"</b><span class='pill'>"+esc(u[2])+" · "+esc(u[1])+"</span></div>";
 }
 static String classPicker(String[] u,String sid)throws Exception{
  StringBuilder b=new StringBuilder("<div class='classes' role='group' aria-label='Registered classes'>");
  for(var c:classes(u[1])){boolean on=c[0].equals(u[3])&&c[1].equals(u[4]);b.append(form("class",sid,hidden("class",c[0]+"-"+c[1])+"<button class='chip' aria-pressed='"+on+"'><b>"+esc(c[0]+"-"+c[1])+"</b>"+esc(c[2])+"</button>"));}
  return b+"</div>";
 }
 static String tags(String[] a){return "<div class='tags'><span>Skills: "+esc(a[5])+"</span><span>Availability: "+esc(a[6])+"</span><span>"+esc(a[8])+"</span></div>";}
 static String fmt(double n){return String.format(Locale.ROOT,"%.0f",n);}
 record Match(String[] t,double[] score){double total(){return Arrays.stream(score).sum();}}
 static String discover(String[] u,String sid)throws Exception{
  int uid=num(u[0]);List<Match> list=new ArrayList<>();
  for(var t:rows("SELECT id,title,description,course,section,skills,slots,role,pref,leader,capacity,active FROM teams WHERE active=1")){
   int tid=num(t[0]);if(member(uid,tid)||count("SELECT count(*) FROM members WHERE team="+tid)>=num(t[10]))continue;
   double[] s=score(u,t);if(s!=null)list.add(new Match(t,s));
  }list.sort(Comparator.comparingDouble(Match::total).reversed());
  StringBuilder b=new StringBuilder("<div class='hero'><span>YOUR NEXT GREAT PROJECT STARTS HERE</span><h1>Find your team, "+esc(u[2])+".</h1><p>Discover classmates with complementary skills and compatible schedules. We only show teams in your exact course and section.</p></div><div class='section'><h2>My classes</h2><span class='pill'>From registration</span></div><p class='muted'>Choose a class to see its teams.</p>"+classPicker(u,sid)+"<div class='stats'><div class='stat'><small>Current course</small><strong>"+esc(u[3])+"</strong></div><div class='stat'><small>Your section</small><strong>"+esc(u[4])+"</strong></div><div class='stat'><small>Eligible teams</small><strong>"+list.size()+"</strong></div></div><div class='section'><h2>Recommended teams</h2><span class='pill'>Same section only</span></div><p class='muted'>Ranked by your compatibility score.</p><label for='team-search'>Search recommended teams</label><input id='team-search' type='search' placeholder='Search team names or skills'><p id='search-count' class='muted small' aria-live='polite'></p>");
  if(list.isEmpty())b.append("<div class='empty'><h3>No eligible teams</h3><p class='muted'>Teams in other sections or courses are hidden.</p><a class='button' href='/?page=teams'>Create a team</a></div>");
  for(var m:list){var t=m.t();var s=m.score();var r=one("SELECT status FROM requests WHERE team="+t[0]+" AND student="+uid);String action=r==null?form("join",sid,hidden("team",t[0])+btn("Request to join")):reopenable(r[0])?"<p class='muted small'>Previous request "+esc(r[0])+"</p>"+form("join",sid,hidden("team",t[0])+btn("Request again")):"<button disabled>Request "+esc(r[0])+"</button>";
   b.append("<article class='match-card'><div><span class='pill'>Academic project</span><h3 style='margin-top:15px'>"+esc(t[1])+"</h3><p class='muted'>"+esc(t[3])+" · Section "+esc(t[4])+" · Seeking "+esc(t[7])+"</p>"+tags(t)+"<p class='muted'>Score breakdown: skills "+fmt(s[0])+"/40 · schedule "+fmt(s[1])+"/30 · role "+fmt(s[2])+"/20 · preferences "+fmt(s[3])+"/10</p></div><div><div class='score'>"+fmt(m.total())+"%</div><small class='muted'>Compatibility</small><div class='bar'><i style='width:"+fmt(m.total())+"%'></i></div>"+action+"</div></article>");}
  return b+panel("My profile","<p class='muted'>Your current skills and availability</p>"+tags(u)+"<p><a href='/?page=profile'>Edit profile</a></p>")+panel("My requests",requestList(u,sid,false));
 }
 static String requestList(String[] u,String sid,boolean actions)throws Exception{
  StringBuilder b=new StringBuilder();for(var r:rows("SELECT requests.id,teams.title,requests.status,teams.course||'-'||teams.section,teams.id,teams.active FROM requests JOIN teams ON teams.id=requests.team WHERE student="+u[0]+" ORDER BY requests.id DESC")){
   b.append("<div class='rowline'>"+esc(r[1])+" ("+esc(r[3])+") · <span class='status'>"+esc(r[2])+"</span>");if(r[2].equals("accepted")&&r[5].equals("1"))b.append(" · <a href='/?page=workspace&team="+r[4]+"'>Open workspace</a>");
   if(actions&&r[2].equals("pending"))b.append(form("cancel",sid,hidden("request",r[0])+btn("Cancel request")));b.append("</div>");}
  return b.length()==0?"<p class='muted'>No requests yet.</p>":b.toString();
 }
 static String profile(String[] u,String sid)throws Exception{
  StringBuilder list=new StringBuilder();for(var c:classes(u[1]))list.append("<span>"+esc(c[0]+"-"+c[1]+" "+c[2])+"</span>");var account=one("SELECT email FROM uni_accounts WHERE uid="+lit(u[1]));
  return panel("University record","<p class='muted'>Read from course registration. It cannot be edited here.</p><div class='rowline'><b>"+esc(u[2])+"</b> · "+esc(u[1])+" · "+esc(account[0])+"</div><div class='rowline'>Registered classes<div class='tags'>"+(list.length()==0?"None":list)+"</div></div>")
   +panel("Matching profile","<p class='muted'>These answers decide your compatibility scores.</p>"+form("profile",sid,"<div class='formgrid'>"+input("skills","Skills (comma-separated)",u[5],false)+input("slots","Availability (comma-separated)",u[6],false)+input("role","Preferred role",u[7],true)+input("pref","Work preference",u[8],true)+"</div><p>"+btn("Save profile")+"</p>"));
 }
 static String teams(String[] u,String sid)throws Exception{
  StringBuilder options=new StringBuilder();for(var c:classes(u[1]))options.append("<option value='"+esc(c[0]+"-"+c[1])+"'"+(c[0].equals(u[3])&&c[1].equals(u[4])?" selected":"")+">"+esc(c[0]+"-"+c[1]+" "+c[2])+"</option>");
  String create=form("create",sid,"<div class='formgrid'><div><label for='class'>Class</label><select id='class' name='class'>"+options+"</select></div>"+input("title","Team name","",true)+input("description","Project description","",true)+input("skills","Required skills","cpp,sql",false)+input("slots","Expected availability","sun,tue",false)+input("role","Seeking role","developer",true)+input("pref","Work preference","remote",true)+"<div><label for='capacity'>Capacity (including leader)</label><input type='number' id='capacity' name='capacity' min='2' max='10' value='4' required></div></div><p>"+btn("Create team")+"</p>");
  StringBuilder list=new StringBuilder();for(var t:rows("SELECT teams.id,title,description,course||'-'||section FROM teams JOIN members ON members.team=teams.id WHERE members.student="+u[0]+" AND teams.active=1")){
   list.append("<div class='rowline'><div class='itemhead'><div><h3>"+esc(t[1])+"</h3><p class='muted'>"+esc(t[3])+" · "+esc(t[2])+"</p></div><a class='button' href='/?page=workspace&team="+t[0]+"'>Open workspace</a></div></div>");}
  return panel("My teams",list.length()==0?"<p class='muted'>You have not joined a team yet.</p>":list.toString())+panel("Create a team","<p class='muted'>Only students registered in the class you choose can find it.</p>"+create);
 }
 static String workspace(String[] u,String sid,int tid)throws Exception{
  int uid=num(u[0]);var t=team(tid);require(t!=null&&t[11].equals("1")&&member(uid,tid),"This workspace is not available to your account.");boolean leader=t[9].equals(u[0]);
  StringBuilder members=new StringBuilder();StringBuilder opts=new StringBuilder();
  for(var a:rows("SELECT users.id,name,username FROM members JOIN users ON users.id=members.student WHERE team="+tid+" AND active=1")){
   members.append("<div class='rowline'>"+esc(a[1])+" · "+esc(a[2])+(a[0].equals(t[9])?" · Leader":"")+"</div>");opts.append("<option value='"+a[0]+"'>"+esc(a[1])+"</option>");}
  // Waiting applicants first, best match at the top; answered requests follow.
  record Applicant(String[] r,String[] user,double[] score){boolean waiting(){return r[1].equals("pending");}double total(){return score==null?-1:Arrays.stream(score).sum();}}
  List<Applicant> applicants=new ArrayList<>();if(leader)for(var r:rows("SELECT id,status,student FROM requests WHERE team="+tid+" ORDER BY id DESC")){String[] a=user(num(r[2]));applicants.add(new Applicant(r,a,eligible(a,t)));}
  applicants.sort(Comparator.comparing(Applicant::waiting).thenComparingDouble(Applicant::total).reversed());
  StringBuilder req=new StringBuilder();boolean best=true;
  for(var a:applicants){var s=a.score();
   req.append("<div class='rowline applicant'><div><b>"+esc(a.user()[2])+"</b> · "+esc(a.user()[1])+" · <span class='status'>"+esc(a.r()[1])+"</span>"+(best&&a.waiting()&&s!=null?" <span class='pill'>Best match</span>":"")+(a.waiting()?tags(a.user())+(s==null?"<p class='muted small'>No longer registered in this class.</p>":"<p class='muted small'>Skills "+fmt(s[0])+"/40 · schedule "+fmt(s[1])+"/30 · role "+fmt(s[2])+"/20 · preferences "+fmt(s[3])+"/10</p>"):"")+"</div>");
   if(a.waiting())req.append("<div><div class='score'>"+(s==null?"–":fmt(a.total())+"%")+"</div><div class='actions'>"+form("approve",sid,hidden("request",a.r()[0])+btn("Accept"))+form("reject",sid,hidden("request",a.r()[0])+btn("Reject"))+"</div></div>");
   req.append("</div>");best=false;}
  StringBuilder tasks=new StringBuilder();for(var r:rows("SELECT tasks.id,title,due,users.name,status,assignee FROM tasks JOIN users ON users.id=tasks.assignee WHERE team="+tid+" ORDER BY due,tasks.id")){
   tasks.append("<div class='rowline'><h3>"+esc(r[1])+"</h3><p class='muted'>Due "+esc(r[2])+" · "+esc(r[3])+" · "+esc(r[4])+"</p>");
   if(leader||r[5].equals(u[0]))tasks.append(form("taskstatus",sid,hidden("task",r[0])+"<label>Status</label><select name='status'>"+Arrays.stream(new String[]{"To do","In progress","Done"}).map(s->"<option"+(s.equals(r[4])?" selected":"")+">"+s+"</option>").reduce("",String::concat)+"</select><p>"+btn("Update status")+"</p>"));tasks.append("</div>");}
  String add=leader?form("task",sid,hidden("team",String.valueOf(tid))+"<div class='formgrid'>"+input("title","Task title","",true)+"<div><label>Deadline</label><input type='date' name='due' min='"+java.time.LocalDate.now()+"' required></div><div><label>Assign to</label><select name='assignee'>"+opts+"</select></div></div><p>"+btn("Add task")+"</p>"):"";
  return "<div class='hero'><span>"+esc(t[3]+"-"+t[4])+"</span><h1>"+esc(t[1])+"</h1><p>"+esc(t[2])+"</p></div>"+panel("Team members <span class='pill'>"+count("SELECT count(*) FROM members WHERE team="+tid)+" of "+t[10]+"</span>",members.toString())+(leader?panel("Join requests",req.length()==0?"<p class='muted'>No requests.</p>":"<p class='muted'>Ranked by compatibility with this team.</p>"+req):"")+panel("Project tasks", (tasks.length()==0?"<p class='muted'>No tasks yet.</p>":tasks.toString())+add);
 }
 static String notifications(String[] u,String sid)throws Exception{
  StringBuilder b=new StringBuilder();for(var r:rows("SELECT message,seen FROM notifications WHERE student="+u[0]+" ORDER BY id DESC"))b.append("<div class='rowline'>"+(r[1].equals("0")?"<span class='pill'>New</span> ":"")+esc(r[0])+"</div>");
  StringBuilder due=new StringBuilder();for(var r:rows("SELECT tasks.title,tasks.due FROM tasks JOIN teams ON teams.id=tasks.team WHERE assignee="+u[0]+" AND tasks.status!='Done' AND teams.active=1 AND due<=date('now','+3 days') ORDER BY due"))due.append("<div class='rowline'>"+esc(r[0])+" · Due "+esc(r[1])+"</div>");
  return (due.length()==0?"":panel("Upcoming or overdue tasks",due.toString()))+panel("Notifications",(b.length()==0?"<p class='muted'>No notifications yet.</p>":b.toString())+form("read",sid,btn("Mark all as read")));
 }
 static String admin(String[] u,String sid)throws Exception{
  require(isAdmin(u),"Administrator access required.");StringBuilder b=new StringBuilder();for(var r:rows("SELECT id,username,name,(SELECT group_concat(course||'-'||section,', ') FROM uni_enrollments WHERE uid=users.username),'',admin,active FROM users ORDER BY id")){
   b.append("<div class='rowline itemhead'><span>"+esc(r[2])+" · "+esc(r[1])+" · "+(r[3].isEmpty()?"Staff":esc(r[3]))+" · "+(r[6].equals("1")?"Active":"Disabled")+"</span>");
   if(!r[5].equals("1"))b.append(form("toggleuser",sid,hidden("user",r[0])+btn(r[6].equals("1")?"Disable":"Enable")));b.append("</div>");}
  StringBuilder t=new StringBuilder();for(var r:rows("SELECT id,title,course,section,active FROM teams ORDER BY id"))t.append("<div class='rowline itemhead'><span>"+esc(r[1])+" · "+esc(r[2])+"-"+esc(r[3])+"</span>"+form("toggleteam",sid,hidden("team",r[0])+btn(r[4].equals("1")?"Archive":"Restore"))+"</div>");
  return panel("Manage users",b.toString())+panel("Manage teams",t.toString());
 }
 static void send(HttpExchange x,int status,String type,String body)throws IOException{
  byte[] bytes=body.getBytes(StandardCharsets.UTF_8);x.getResponseHeaders().set("Content-Type",type+"; charset=utf-8");x.getResponseHeaders().set("Cache-Control",type.equals("text/css")||type.equals("application/javascript")?"public, max-age=31536000":"no-store");x.getResponseHeaders().set("X-Content-Type-Options","nosniff");x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self'; form-action 'self'; frame-ancestors 'none'");if(x.getRequestMethod().equals("HEAD")){x.sendResponseHeaders(status,-1);x.close();return;}x.sendResponseHeaders(status,bytes.length);try(var o=x.getResponseBody()){o.write(bytes);}
 }
 static void redirect(HttpExchange x,String loc)throws IOException{x.getResponseHeaders().set("Location",loc);x.sendResponseHeaders(303,-1);x.close();}
 static String url(String s){return URLEncoder.encode(s,StandardCharsets.UTF_8);}
 static String message(String route,String msg){return route+(route.contains("?")?"&":"?")+"msg="+url(msg);}
 static String action(HttpExchange x,Map<String,String> f,String sid,String[] u)throws Exception{
  String act=val(f,"action");int uid=u==null?0:num(u[0]);
  if(act.equals("login")){
   String account=field(f,"account",80);
   String[] a=one("SELECT uid,password,name,staff FROM uni_accounts WHERE uid="+lit(account.toUpperCase(Locale.ROOT))+" OR email="+lit(account.toLowerCase(Locale.ROOT)));
   require(a!=null&&valid(val(f,"password"),a[1]),"Incorrect university ID or password.");
   boolean first=sync(a[0],a[2],a[3].equals("1"));String[] r=one("SELECT id,active FROM users WHERE username="+lit(a[0]));require(r[1].equals("1"),"This account is disabled in UniMatch.");
   startSession(x,sid,num(r[0]));return first?message("/?page=profile","Welcome, "+a[2]+". Your classes came from registration. Add your skills to get better matches."):a[3].equals("1")?"/?page=admin":"/";
  }
  if(act.equals("guest"))return startSession(x,sid,guest());
  require(u!=null&&sid.equals(val(f,"csrf")),"Please sign in again.");
  if(act.equals("logout")){sessions.remove(sid);x.getResponseHeaders().add("Set-Cookie","UM=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0");return "/";}
  synchronized(WRITE){return change(act,f,u,uid);}
 }
 // Everything that changes data runs one at a time, so two people cannot take the last place in a team.
 static String change(String act,Map<String,String> f,String[] u,int uid)throws Exception{
  switch(act){
   case "profile":
    sql("UPDATE users SET skills="+lit(optional(f,"skills",160))+", slots="+lit(optional(f,"slots",160))+", role="+lit(field(f,"role",100))+", pref="+lit(field(f,"pref",100))+" WHERE id="+uid);return message("/?page=profile","Profile saved.");
   case "class":{
    String[] c=val(f,"class").split("-",2);require(c.length==2&&inClass(u,c[0],c[1])!=null,"You are not registered in that class.");
    sql("UPDATE users SET course="+lit(c[0])+",section="+lit(c[1])+" WHERE id="+uid);return "/";}
   case "create":{
    String[] c=val(f,"class").split("-",2);require(c.length==2&&inClass(u,c[0],c[1])!=null,"You are not registered in that class.");
    int cap=num(val(f,"capacity"));require(cap>=2&&cap<=10,"Capacity must be between 2 and 10.");
    String[] values={field(f,"title",100),field(f,"description",160),c[0],c[1],optional(f,"skills",160),optional(f,"slots",160),field(f,"role",100),field(f,"pref",100)};
    sql("BEGIN;INSERT INTO teams(title,description,course,section,skills,slots,role,pref,leader,capacity) VALUES("+String.join(",",Arrays.stream(values).map(UniMatch::lit).toList())+","+uid+","+cap+");INSERT INTO members VALUES(last_insert_rowid(),"+uid+");COMMIT;");return message("/?page=teams","Team created.");}
   case "join":{
    int tid=num(val(f,"team"));var t=team(tid);require(t!=null&&t[11].equals("1")&&eligible(u,t)!=null&&!member(uid,tid),"Team is not eligible.");require(count("SELECT count(*) FROM members WHERE team="+tid)<num(t[10]),"Team is full.");var old=one("SELECT id,status FROM requests WHERE team="+tid+" AND student="+uid);require(old==null||reopenable(old[1]),"Request already exists.");
    sql("BEGIN;"+(old==null?"INSERT INTO requests(team,student,status) VALUES("+tid+","+uid+",'pending');":"UPDATE requests SET status='pending' WHERE id="+old[0]+";")+"INSERT INTO notifications(student,message) VALUES("+t[9]+","+lit(u[2]+" requested to join "+t[1]) +");COMMIT;");return message("/","Request submitted (pending).");}
   case "cancel":{
    int rid=num(val(f,"request"));require(one("SELECT id FROM requests WHERE id="+rid+" AND student="+uid+" AND status='pending'")!=null,"Request cannot be cancelled.");sql("UPDATE requests SET status='cancelled' WHERE id="+rid);return message("/?page=requests","Request cancelled.");}
   case "approve":case "reject":{
    int rid=num(val(f,"request"));var r=one("SELECT team,student,status FROM requests WHERE id="+rid);require(r!=null&&r[2].equals("pending"),"Request is no longer pending.");int tid=num(r[0]);var t=team(tid);var applicant=user(num(r[1]));require(t!=null&&t[9].equals(u[0])&&t[11].equals("1"),"Only this team's leader may review requests.");
    if(act.equals("approve")){require(applicant!=null&&applicant[10].equals("1")&&eligible(applicant,t)!=null,"Applicant is not eligible.");require(count("SELECT count(*) FROM members WHERE team="+tid)<num(t[10]),"Team is full.");}
    String status=act.equals("approve")?"accepted":"rejected";
    sql("BEGIN;UPDATE requests SET status="+lit(status)+" WHERE id="+rid+";"+(act.equals("approve")?"INSERT INTO members VALUES("+tid+","+r[1]+");":"")+"INSERT INTO notifications(student,message) VALUES("+r[1]+","+lit("Your request for "+t[1]+" was "+status)+");COMMIT;");return message("/?page=workspace&team="+tid,"Request "+status+".");}
   case "task":{
    int tid=num(val(f,"team")),assignee=num(val(f,"assignee"));var t=team(tid);require(t!=null&&t[11].equals("1")&&t[9].equals(u[0])&&member(assignee,tid)&&user(assignee)[10].equals("1"),"Only the leader can assign tasks to active members.");
    String title=field(f,"title",100),due=field(f,"due",10);java.time.LocalDate day;try{day=java.time.LocalDate.parse(due);}catch(Exception e){throw new IllegalArgumentException("Invalid deadline.");}require(!day.isBefore(java.time.LocalDate.now()),"The deadline cannot be in the past.");
    sql("BEGIN;INSERT INTO tasks(team,title,due,assignee,status) VALUES("+tid+","+lit(title)+","+lit(due)+","+assignee+",'To do');INSERT INTO notifications(student,message) VALUES("+assignee+","+lit("New task: "+title+" · due "+due)+");COMMIT;");return message("/?page=workspace&team="+tid,"Task assigned.");}
   case "taskstatus":{
    int id=num(val(f,"task"));var r=one("SELECT team,assignee,title FROM tasks WHERE id="+id);require(r!=null,"Task not found.");int tid=num(r[0]);var t=team(tid);require(t!=null&&t[11].equals("1")&&member(uid,tid)&&(t[9].equals(u[0])||r[1].equals(u[0])),"You cannot update this task.");
    String status=val(f,"status");require(List.of("To do","In progress","Done").contains(status),"Invalid task status.");sql("UPDATE tasks SET status="+lit(status)+" WHERE id="+id);notifyUser(num(t[9]),"Task "+r[2]+" is now "+status);return message("/?page=workspace&team="+tid,"Task updated.");}
   case "read":sql("UPDATE notifications SET seen=1 WHERE student="+uid);return "/?page=notifications";
   case "toggleuser":{
    require(isAdmin(u),"Administrator access required.");int id=num(val(f,"user"));sql("UPDATE users SET active=1-active WHERE id="+id+" AND admin=0");sessions.entrySet().removeIf(e->e.getValue()==id);return message("/?page=admin","User status updated.");}
   case "toggleteam":require(isAdmin(u),"Administrator access required.");sql("UPDATE teams SET active=1-active WHERE id="+num(val(f,"team")));return message("/?page=admin","Team status updated.");
   default:throw new IllegalArgumentException("Unknown action.");
  }
 }
 static void handle(HttpExchange x)throws IOException{
  String path=x.getRequestURI().getPath(),sid=cookie(x);Map<String,String> q=parse(Optional.ofNullable(x.getRequestURI().getRawQuery()).orElse(""));String[] u=null;String act="";Map<String,String> f=Map.of();
  DEVICE.set(Device.of(x.getRequestHeaders().getFirst("User-Agent")));
  try{
   if(path.equals("/healthz")){send(x,200,"text/plain","ok");return;}
   String host=x.getRequestHeaders().getFirst("Host");if(host==null||(!PUBLIC&&!host.matches("(127\\.0\\.0\\.1|localhost)(:[0-9]+)?"))){send(x,403,"text/plain","Use localhost.");return;}
   if(path.equals("/style.css")||path.equals("/app.js")){send(x,200,path.endsWith("css")?"text/css":"application/javascript",Files.readString(ROOT.resolve("web"+path)));return;}
   Integer signedIn=sessions.get(sid);if(signedIn!=null){u=user(signedIn);if(u==null||!u[10].equals("1")){sessions.remove(sid);u=null;}}
   if(x.getRequestMethod().equals("POST")&&path.equals("/action")){
    String origin=x.getRequestHeaders().getFirst("Origin"),fetch=x.getRequestHeaders().getFirst("Sec-Fetch-Site");
    require(!"cross-site".equals(fetch)&&(origin==null||origin.equals("http://"+host)||origin.equals("https://"+host)),"Cross-site request rejected.");
    byte[] data=x.getRequestBody().readNBytes(16385);require(data.length<=16384,"Request too large.");f=parse(new String(data,StandardCharsets.UTF_8));act=val(f,"action");redirect(x,action(x,f,sid,u));return;
   }
   require(List.of("GET","HEAD").contains(x.getRequestMethod()),"Unsupported method.");
   if(path.equals("/live")){if(u==null)send(x,401,"text/plain","");else send(x,200,"text/plain",String.join("\n",live(u)));return;}
   if(u==null){send(x,200,"text/html",auth(q.getOrDefault("msg",""),false,""));return;}
   String page=q.getOrDefault("page","discover"),top=mainHead(u,page,sid);String content=switch(page){case "discover"->discover(u,sid);case "profile"->profile(u,sid);case "requests"->panel("My requests",requestList(u,sid,true));case "teams"->teams(u,sid);case "workspace"->workspace(u,sid,num(q.get("team")));case "notifications"->notifications(u,sid);case "admin"->admin(u,sid);default->throw new IllegalArgumentException("Page not found.");};
   send(x,200,"text/html",top+notice(q.getOrDefault("msg",""),false)+content+"<footer>UniMatch · Academic demonstration. Use sample data only.<br>"+deviceLabel()+"</footer></main></body></html>");
  }catch(IllegalArgumentException e){try{if(u==null)send(x,400,"text/html",auth(e.getMessage(),true,val(f,"account")));else send(x,400,"text/html",mainHead(u,"discover",sid)+notice(e.getMessage(),true)+"<a class='button' href='/'>Back to dashboard</a></main></body></html>");}catch(Exception err){send(x,400,"text/plain","Request rejected.");}}
  catch(Exception e){e.printStackTrace();send(x,500,"text/plain","Application error. See server terminal.");}
 }
 public static void main(String[] args)throws Exception{
  System.setProperty("sun.net.httpserver.nodelay","true");System.setProperty("sun.net.httpserver.maxReqTime","20");
  init();String hostPort=System.getenv("PORT");int port=args.length>0?Integer.parseInt(args[0]):PUBLIC&&hostPort!=null?Integer.parseInt(hostPort):18765;
  HttpServer server=HttpServer.create(new InetSocketAddress(PUBLIC?"0.0.0.0":"127.0.0.1",port),100);server.createContext("/",UniMatch::handle);
  server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(16));server.start();System.out.println("UniMatch running at http://127.0.0.1:"+port+" — Ctrl+C to stop.");
 }
}
