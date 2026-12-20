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
 static final int MAX_TESTERS=500;
 static final String TEAM="id,title,description,course,section,skills,slots,role,pref,leader,capacity,active,meets";
 static final String[] SKILLS={"cpp","java","python","sql","css","figma","testing","data"},ACADEMIC={"writing","research","presenting","math","business"},
  STRENGTHS={"organizing","deadlines","leading","communicating","problem solving","ideas","detail","feedback","helping"},PROJECTS={"none","1-2","3-5","6+"},HOURS={"2-4","5-8","9+"},DAYS={"sun","mon","tue","wed","thu","fri","sat"},ROLES={"developer","designer","tester","writer","project lead"},PREFS={"remote","on campus"};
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
 // Password hashing is slow on purpose. Two at a time leaves room for everyone who is just browsing.
 static final java.util.concurrent.Semaphore HASHING=new java.util.concurrent.Semaphore(2,true);
 static String hash(String pass,String salt)throws Exception{
  HASHING.acquire();try{return pbkdf2(pass,salt);}finally{HASHING.release();}
 }
 static String pbkdf2(String pass,String salt)throws Exception{
  byte[] v=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pass.toCharArray(),HexFormat.of().parseHex(salt),120000,256)).getEncoded();return salt+":"+HexFormat.of().formatHex(v);
 }
 static String password(String p)throws Exception{return hash(p,tok());}
 static boolean valid(String p,String h)throws Exception{return MessageDigest.isEqual(hash(p,h.split(":")[0]).getBytes(StandardCharsets.UTF_8),h.getBytes(StandardCharsets.UTF_8));}
 static String[] user(int id)throws Exception{return one("SELECT id,username,name,course,section,skills,slots,role,pref,admin,active,bio,strengths,projects,past,hours FROM users WHERE id="+id);}
 static String[] team(int id)throws Exception{return one("SELECT "+TEAM+" FROM teams WHERE id="+id);}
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
 static String list(Map<String,String> f,String k){String x=String.join(",",tokens(val(f,k)));require(x.length()<=160,k+" is too long.");return x;}
 static String optional(Map<String,String> f,String k,int max){String x=val(f,k);require(x.length()<=max,k+" is too long.");return x;}
 // A notification about a join request carries the request, so the page can offer Accept, Reject, View profile or View team.
 static String alert(String student,String message,String request){return "INSERT INTO notifications(student,message,request) VALUES("+student+","+lit(message)+","+request+");";}
 static void notifyUser(int uid,String message)throws Exception{sql("INSERT INTO notifications(student,message) VALUES("+uid+","+lit(message)+")");}

 // --- Simulated university system (uni_ tables). It owns identity and class registration; UniMatch only reads it.
 static String values(String... v){return String.join(",",Arrays.stream(v).map(UniMatch::lit).toList());}
 static String uniAccount(String uid,String name,String major,String year,String hashedPassword,boolean staff){return "INSERT INTO uni_accounts(uid,email,name,major,year,password,staff) VALUES("+values(uid,uid.toLowerCase(Locale.ROOT)+"@uni.example",name,major,year,hashedPassword)+","+(staff?1:0)+");";}
 static String enroll(String uid,String... classes){StringBuilder q=new StringBuilder();for(String c:classes)q.append("INSERT INTO uni_enrollments VALUES("+values(uid,c.split("-")[0],c.split("-")[1])+");");return q.toString();}
 static List<String[]> classes(String uid)throws Exception{return rows("SELECT e.course,e.section,c.title FROM uni_enrollments e JOIN uni_courses c ON c.course=e.course AND c.section=e.section WHERE e.uid="+lit(uid)+" ORDER BY e.rowid");}
 // The student as seen in one class, or null if the university has no registration for them there.
 static String[] inClass(String[] u,String course,String section)throws Exception{
  if(count("SELECT count(*) FROM uni_enrollments WHERE uid="+lit(u[1])+" AND course="+lit(course)+" AND section="+lit(section))==0)return null;
  String[] v=u.clone();v[3]=course;v[4]=section;return v;
 }
 static double[] eligible(String[] u,String[] t)throws Exception{String[] v=inClass(u,t[3],t[4]);return v==null?null:score(v,t);}
 // --- UniMatch profiles: skills and preferences, linked to the university account by its ID.
 static String addUser(String uid,String name,String classCode,String skills,String slots,String role,String pref,String bio,boolean admin){
  String[] c=classCode.split("-");return "INSERT INTO users(username,name,course,section,skills,slots,role,pref,bio,admin) VALUES("+values(uid,name,c[0],c[1],skills,slots,role,pref,bio)+","+(admin?1:0)+");";
 }
 // Runs at every sign-in: creates the profile the first time, then keeps name and current class in step with the university.
 static boolean sync(String uid,String name,boolean staff)throws Exception{
  synchronized(WRITE){
   var list=classes(uid);require(staff||!list.isEmpty(),"The university has no registered classes for this account.");String first=staff?"ADMIN-00":list.get(0)[0]+"-"+list.get(0)[1];
   String[] row=one("SELECT id,course,section FROM users WHERE username="+lit(uid));
   if(row==null){sql(addUser(uid,name,first,"","","developer","remote","",staff));return true;}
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
 static String person(String uid,String name,String major,String year,String hashed,String classes,String skills,String slots,String role,String pref,String bio){
  String[] c=classes.split(" ");return uniAccount(uid,name,major,year,hashed,false)+enroll(uid,c)+addUser(uid,name,c[0],skills,slots,role,pref,bio,false);
 }
 // Answers the registrar can't know: strengths in group work, past projects and weekly hours.
 static String extras(String uid,String strengths,String projects,String past,String hours){return "UPDATE users SET strengths="+lit(strengths)+",projects="+lit(projects)+",past="+lit(past)+",hours="+lit(hours)+" WHERE username='"+uid+"';";}
 static String idOf(String uid){return "(SELECT id FROM users WHERE username='"+uid+"')";}
 // The first uid is the leader; the rest are members.
 static String sampleTeam(String title,String description,String meets,String classCode,String skills,String slots,String role,String pref,int capacity,String... uids){
  String[] c=classCode.split("-");StringBuilder q=new StringBuilder("INSERT INTO teams(title,description,meets,course,section,skills,slots,role,pref,leader,capacity) VALUES("+values(title,description,meets,c[0],c[1],skills,slots,role,pref)+","+idOf(uids[0])+","+capacity+");");
  for(String uid:uids)q.append("INSERT INTO members VALUES((SELECT max(id) FROM teams),"+idOf(uid)+");");return q.toString();
 }
 static String sampleTask(String title,int dueInDays,String uid,String status){return "INSERT INTO tasks(team,title,due,assignee,status) VALUES(1,"+values(title,java.time.LocalDate.now().plusDays(dueInDays).toString())+","+idOf(uid)+","+lit(status)+");";}
 static String sampleRequest(String uid,String name){return "INSERT INTO requests(team,student,status) VALUES(1,"+idOf(uid)+",'pending');"+alert(idOf("U1002"),name+" requested to join Software Project","(SELECT max(id) FROM requests)");}
 static void init()throws Exception{
  Files.createDirectories(ROOT.resolve("data"));
  if(count("SELECT count(*) FROM pragma_table_info('users')")>0&&(count("SELECT count(*) FROM pragma_table_info('users') WHERE name='hours'")==0||count("SELECT count(*) FROM pragma_table_info('notifications') WHERE name='request'")==0)){ // data from an older version of the site
   engine.destroy();engine.waitFor();engine=null;Files.move(Path.of(DB),Path.of(DB+".old"),StandardCopyOption.REPLACE_EXISTING);System.out.println("Older data was moved to data/unimatch.db.old.");
  }
  sql(Files.readString(ROOT.resolve("src/schema.sql")));
  if(count("SELECT count(*) FROM users")==0){
   String demo=password(secret("DEMO_PASSWORD","demo1234")),adminPass=password(secret("ADMIN_PASSWORD","admin1234"));
   StringBuilder q=new StringBuilder("BEGIN;");
   for(String c:new String[]{"CSIS330-01-Software Engineering","CSIS330-02-Software Engineering","CSIS320-01-Theory of Languages","CSIS405-01-Computer Networks","MATH203-01-Calculus III","MATH203-02-Calculus III","ENGL102-01-Academic Writing","BUSN201-01-Principles of Marketing","CSIS210-01-Data Structures","CSIS250-01-Database Systems","CSIS340-01-Web Development","ENGR200-01-Electric Circuits","GRDS210-01-Interaction Design","STAT201-01-Statistics","ECON101-01-Microeconomics"})q.append("INSERT INTO uni_courses VALUES("+values(c.split("-"))+");");
   String cs="Computer Science",is="Information Systems",gd="Graphic Design",j="Junior",n="Senior";
   q.append(person("U1001","Alya",cs,j,demo,"CSIS330-01 CSIS320-01 MATH203-02","cpp,sql","sun,tue","developer","remote","I like building the parts nobody sees. Happiest with a clear task list."));
   q.append(person("U1002","Omar",is,n,demo,"CSIS330-01 MATH203-02","figma,presenting","sun,tue","designer","remote","I keep the team organised and look after the design and the final talk."));
   q.append(person("U1003","Sara",cs,j,demo,"CSIS330-02 CSIS320-01","cpp","sun,tue","developer","remote","Second project course. I prefer small, regular meetings."));
   q.append(person("U1004","Noor",cs,n,demo,"CSIS405-01 MATH203-01","cpp","sun,tue","developer","remote","Interested in networks and security."));
   q.append(uniAccount("U1005","Layla",cs,j,demo,false)+enroll("U1005","CSIS330-01","CSIS405-01")); // has never opened UniMatch: shows first sign-in
   q.append(person("U1006","Yousef",cs,n,demo,"CSIS330-01 CSIS320-01","cpp,testing","sun,tue","developer","remote","C++ is my strongest language. I test as I go."));
   q.append(person("U1007","Dana",is,j,demo,"CSIS330-01 MATH203-02 CSIS250-01","sql,research","sun,wed","developer","remote","Good with databases and writing up decisions."));
   q.append(person("U1008","Khaled",cs,j,demo,"CSIS330-01 CSIS405-01","python","tue,thu","tester","on campus","I find the bugs. Free most afternoons on campus."));
   q.append(person("U1009","Hessa",cs,n,demo,"CSIS330-01 CSIS320-01","python,sql","mon,wed","developer","on campus","Student council member, so I know what events need."));
   q.append(person("U1010","Reem",gd,j,demo,"CSIS330-01 MATH203-02 GRDS210-01","figma,presenting","tue,thu","designer","on campus","I turn rough ideas into screens people understand."));
   q.append(person("U1011","Faisal",is,j,demo,"CSIS330-01 CSIS320-01","css,research","sun,tue","developer","remote","Front-end work and user interviews."));
   q.append(person("U1012","Mariam",cs,n,demo,"CSIS330-02 CSIS405-01","java,css","sun,thu","developer","on campus","Comfortable leading and reviewing code."));
   q.append(person("U1013","Bader",cs,j,demo,"CSIS330-01 MATH203-02","java,testing","tue,thu","developer","on campus","Android apps in my free time."));
   q.append(person("U1014","Lulwa",is,n,demo,"CSIS330-01 CSIS320-01","writing,presenting","mon,wed","writer","on campus","I handle reports so the team can focus on building."));
   q.append(person("U1015","Zaid",cs,j,demo,"CSIS330-02 CSIS405-01 STAT201-01","python,sql","sun,thu","developer","on campus","I enjoy data and back-end work."));
   q.append(extras("U1001","problem solving,deadlines,detail","3-5","Built a library booking page in CSIS 250; I wrote the database and the queries.","5-8"));
   q.append(extras("U1002","organizing,leading,communicating","6+","Led a five-person marketing plan project and presented it to a real client.","9+"));
   q.append(extras("U1003","detail,feedback","1-2","A small Java game in my programming course.","2-4"));
   q.append(extras("U1004","problem solving","1-2","","5-8"));
   q.append(extras("U1006","problem solving,detail,deadlines","3-5","Wrote the back end and tests for a parking app in CSIS 210.","5-8"));
   q.append(extras("U1007","organizing,communicating,deadlines","3-5","Designed the database for a student club's membership system.","5-8"));
   q.append(extras("U1008","detail,feedback","1-2","Tested a classmate's mobile app and wrote the bug report.","2-4"));
   q.append(extras("U1009","leading,communicating,ideas","3-5","Turned the student council's event sign-up sheet into a small web form.","5-8"));
   q.append(extras("U1010","ideas,communicating,detail","3-5","Designed the screens for a food ordering app in an interaction design course.","5-8"));
   q.append(extras("U1011","communicating,helping","1-2","Ran user interviews for a library app project.","5-8"));
   q.append(extras("U1012","leading,organizing,problem solving","6+","Led the code reviews for a four-person web project.","9+"));
   q.append(extras("U1013","problem solving,helping","1-2","Built an Android to-do app on my own.","5-8"));
   q.append(extras("U1014","organizing,deadlines,communicating","6+","Wrote and edited the final reports for three group projects.","5-8"));
   q.append(extras("U1015","problem solving,ideas","3-5","Analysed survey data for a statistics project and presented the results.","5-8"));
   q.append(uniAccount("ADMIN","Administrator","","",adminPass,true)+addUser("ADMIN","Administrator","ADMIN-00","","","administrator","","",true));
   q.append(sampleTeam("Software Project","We are building a small tool that helps student clubs share equipment instead of buying it twice. The requirements are written and the database is next.","Sunday and Tuesday at 6 pm, online","CSIS330-01","cpp,sql","sun,tue","developer","remote",6,"U1002","U1006"));
   q.append(sampleTeam("Campus Events App","One place to find club events and sign up for them. We already have three clubs willing to try it.","Monday and Wednesday after class, library","CSIS330-01","python,sql","mon,wed","tester","on campus",4,"U1009","U1014"));
   q.append(sampleTeam("Study Buddy","Helps you find someone to revise with before an exam, matched by course and free time.","Tuesday and Thursday at 2 pm, student center","CSIS330-01","java,sql","tue,thu","developer","on campus",4,"U1010","U1013"));
   q.append(sampleTeam("Library Seat Finder","Shows free library seats before you walk over. We need a designer to shape the map screen.","Sunday and Tuesday evenings, online","CSIS330-01","figma,css","sun,tue","designer","remote",5,"U1011"));
   q.append(sampleTeam("Clinic Booking","Book a campus clinic appointment online instead of queuing.","Sunday and Thursday at noon, computer lab","CSIS330-02","java,css","sun,thu","tester","on campus",4,"U1012","U1015"));
   q.append(sampleTeam("Mini Compiler","Design a small language, then write its parser and interpreter.","Monday and Wednesday at 4 pm, computer lab","CSIS320-01","cpp,java","mon,wed","developer","on campus",4,"U1009","U1014"));
   q.append(sampleTeam("Calculus Project Group","Model a real problem with multivariable calculus and present the result.","Sunday and Tuesday at 8 pm, online","MATH203-02","python,presenting","sun,tue","writer","remote",4,"U1010","U1013"));
   q.append(sampleTeam("Network Monitor","Shows which campus access points are busy, using sample data.","Tuesday and Thursday evenings, online","CSIS405-01","cpp,python","tue,thu","developer","remote",4,"U1012","U1015"));
   q.append(sampleTeam("Bookstore Inventory","A database for a small campus bookstore: stock, orders and weekly reports.","Sunday and Wednesday at 5 pm, online","CSIS250-01","sql,data","sun,wed","developer","remote",4,"U1007"));
   q.append(sampleTeam("Campus Map Redesign","Redesign the campus map so new students find their rooms faster.","Tuesday and Thursday at 1 pm, design studio","GRDS210-01","figma,research","tue,thu","designer","on campus",4,"U1010"));
   q.append(sampleTeam("Campus Cafe Survey","Survey students about campus cafes and present what the data says.","Sunday and Thursday at 3 pm, library","STAT201-01","data,presenting","sun,thu","writer","on campus",4,"U1015"));
   q.append(sampleTask("Write the requirements",0,"U1006","Done")+sampleTask("Design the database",2,"U1002","In progress")+sampleTask("Build the sign-in page",5,"U1006","To do"));
   q.append(sampleRequest("U1007","Dana")+sampleRequest("U1008","Khaled")+"COMMIT;");sql(q.toString());
  }
 }
 static String pick(String... options){return options[RANDOM.nextInt(options.length)];}
 // --- Account creation. The registrar's record exists before the student arrives: the site looks it up by university ID and
 // the student only adds a password. For the demo, the site hands out an invented ID and prepares a record for it.
 static class Record{final String uid,major,year;final List<String> classes;String name;Record(String uid,String major,String year,List<String> classes){this.uid=uid;this.major=major;this.year=year;this.classes=classes;}}
 static final Map<String,Record> records=Collections.synchronizedMap(new LinkedHashMap<>(){protected boolean removeEldestEntry(Map.Entry<String,Record> e){return size()>2000;}});
 // Every tester shares CSIS330-01, the class being presented, so they can meet in the same teams.
 // Major, year and the other classes are drawn at random to give the audience the variety of a real class.
 static final Map<String,String[]> MAJORS=new LinkedHashMap<>();
 static{
  MAJORS.put("Computer Science",new String[]{"CSIS210-01","CSIS250-01","CSIS320-01","CSIS405-01","MATH203-01","MATH203-02"});
  MAJORS.put("Information Systems",new String[]{"CSIS250-01","CSIS340-01","BUSN201-01","STAT201-01"});
  MAJORS.put("Computer Engineering",new String[]{"ENGR200-01","CSIS210-01","CSIS405-01","MATH203-01","MATH203-02"});
  MAJORS.put("Electrical Engineering",new String[]{"ENGR200-01","MATH203-01","MATH203-02","STAT201-01"});
  MAJORS.put("Graphic Design",new String[]{"GRDS210-01","CSIS340-01","ENGL102-01"});
  MAJORS.put("Business Administration",new String[]{"BUSN201-01","ECON101-01","STAT201-01"});
  MAJORS.put("Mathematics",new String[]{"MATH203-01","MATH203-02","STAT201-01","CSIS210-01"});
 }
 static final String[] GENERAL={"ENGL102-01","ECON101-01","STAT201-01","BUSN201-01"};
 static String prepareRecord()throws Exception{
  String uid;do uid="U"+(2000+RANDOM.nextInt(8000));while(taken(uid));
  String major=pick(MAJORS.keySet().toArray(String[]::new));var pool=new ArrayList<>(List.of(MAJORS.get(major)));Collections.shuffle(pool,RANDOM);
  var general=new ArrayList<>(List.of(GENERAL));Collections.shuffle(general,RANDOM);pool.addAll(general);
  var classes=new ArrayList<String>();classes.add("CSIS330-01");var courses=new HashSet<String>();courses.add("CSIS330");int want=3+RANDOM.nextInt(3);
  for(String c:pool)if(classes.size()<want&&courses.add(c.split("-")[0]))classes.add(c);
  String token=tok();records.put(token,new Record(uid,major,pick("Freshman","Sophomore","Junior","Senior"),classes));return token;
 }
 static boolean taken(String uid)throws Exception{synchronized(records){for(var x:records.values())if(x.uid.equals(uid))return true;}return count("SELECT count(*) FROM uni_accounts WHERE uid="+lit(uid))>0;}
 static int activate(Record x,String pass)throws Exception{
  String hashed=password(pass); // slow on purpose, so it runs outside the lock
  synchronized(WRITE){
   require(count("SELECT count(*) FROM uni_accounts WHERE uid="+lit(x.uid))==0,"This ID already has an account. Please sign in.");require(count("SELECT count(*) FROM uni_accounts WHERE uid LIKE 'U%'")<MAX_TESTERS,"The demo is full.");
   sql("BEGIN;"+uniAccount(x.uid,x.name,x.major,x.year,hashed,false)+enroll(x.uid,x.classes.toArray(String[]::new))+addUser(x.uid,x.name,x.classes.get(0),"","","developer","remote","",false)+"COMMIT;");
   return num(one("SELECT id FROM users WHERE username="+lit(x.uid))[0]);
  }
 }
 static String startSession(HttpExchange x,String old,int uid){
  String s=tok();sessions.remove(old);sessions.put(s,uid);
  x.getResponseHeaders().add("Set-Cookie","UM="+s+"; Path=/; HttpOnly; SameSite=Strict"+("https".equals(x.getRequestHeaders().getFirst("X-Forwarded-Proto"))?"; Secure":""));return "/";
 }
 static Map<String,String> parse(String body){Map<String,String> m=new HashMap<>();for(String pair:body.split("&")){String[] kv=pair.split("=",2);if(kv.length==2)m.merge(URLDecoder.decode(kv[0],StandardCharsets.UTF_8),URLDecoder.decode(kv[1],StandardCharsets.UTF_8),(a,b)->a+","+b);}return m;}
 static String cookie(HttpExchange x){String c=x.getRequestHeaders().getFirst("Cookie");if(c!=null)for(String a:c.split(";"))if(a.trim().startsWith("UM="))return a.trim().substring(3);return "";}
 static String input(String k,String label,String v,boolean required){return "<div><label for='"+k+"'>"+label+"</label><input id='"+k+"' name='"+k+"' value='"+esc(v)+"'"+(required?" required":"")+" maxlength='160'></div>";}
 static String area(String k,String label,String v,boolean required){return "<div class='span2'><label for='"+k+"'>"+label+"</label><textarea id='"+k+"' name='"+k+"' rows='3'"+(required?" required":"")+" maxlength='200'>"+esc(v)+"</textarea></div>";}
 static Set<String> tokens(String v){var out=new LinkedHashSet<String>();for(String x:v.split(","))if(!x.isBlank())out.add(x.trim().toLowerCase(Locale.ROOT));return out;}
 static String pretty(String v){return switch(v){case "cpp"->"C++";case "sql"->"SQL";case "css"->"HTML & CSS";case "figma"->"Figma";case "data"->"Data analysis";case "math"->"Math";case "deadlines"->"Meeting deadlines";case "leading"->"Leading a team";case "ideas"->"Creative ideas";case "detail"->"Attention to detail";case "feedback"->"Taking feedback";case "helping"->"Helping others";case "none"->"None yet";case "1-2"->"1–2 projects";case "3-5"->"3–5 projects";case "6+"->"6 or more projects";case "2-4"->"2–4 hours a week";case "5-8"->"5–8 hours a week";case "9+"->"9 or more hours a week";case "sun"->"Sunday";case "mon"->"Monday";case "tue"->"Tuesday";case "wed"->"Wednesday";case "thu"->"Thursday";case "fri"->"Friday";case "sat"->"Saturday";default->v.isEmpty()?v:v.substring(0,1).toUpperCase(Locale.ROOT)+v.substring(1);};}
 static String words(Collection<String> v){var x=v.stream().map(UniMatch::pretty).toList();return x.size()<2?String.join("",x):String.join(", ",x.subList(0,x.size()-1))+" and "+x.get(x.size()-1);}
 static String label(String k,String text,String hint){return "<div class='span2'><span class='field'>"+text+"</span>"+(hint.isEmpty()?"":"<p class='muted small'>"+hint+"</p>");}
 static String choices(String k,String[] options,Set<String> chosen){
  StringBuilder b=new StringBuilder("<div class='choices' role='group'>");for(String o:options)b.append("<label class='choice'><input type='checkbox' name='"+k+"' value='"+o+"'"+(chosen.contains(o)?" checked":"")+"><span>"+esc(pretty(o))+"</span></label>");return b+"</div>";
 }
 static String skillPicker(String text,String hint,String value){
  var other=tokens(value);other.removeAll(List.of(SKILLS));other.removeAll(List.of(ACADEMIC));
  return label("skills",text,hint)+"<p class='group'>Technical</p>"+choices("skills",SKILLS,tokens(value))+"<p class='group'>Academic</p>"+choices("skills",ACADEMIC,tokens(value))+"<label for='skills_more'>Anything else? (comma-separated)</label><input id='skills_more' name='skills' maxlength='80' value='"+esc(String.join(", ",other))+"'></div>";
 }
 static String strengthPicker(String text,String hint,String value){return label("strengths",text,hint)+choices("strengths",STRENGTHS,tokens(value))+"</div>";}
 static String choice(Map<String,String> f,String k,String[] options){String x=val(f,k);require(List.of(options).contains(x),"Please choose a valid "+k+".");return x;}
 static String dayPicker(String text,String hint,String value){return label("slots",text,hint)+choices("slots",DAYS,tokens(value))+"</div>";}
 static String select(String k,String text,String[] options,String value){
  var all=new LinkedHashSet<>(List.of(options));if(!value.isBlank())all.add(value);StringBuilder b=new StringBuilder("<div><label for='"+k+"'>"+text+"</label><select id='"+k+"' name='"+k+"'>");
  for(String o:all)b.append("<option value='"+esc(o)+"'"+(o.equals(value)?" selected":"")+">"+esc(pretty(o))+"</option>");return b+"</select></div>";
 }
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
 static String steps(String... items){StringBuilder b=new StringBuilder("<ol class='steps'>");for(String i:items)b.append("<li>"+i+"</li>");return b+"</ol>";}
 static String auth(String msg,boolean error,String typed)throws IOException{
  String start=panel("New here?","<p class='muted'>Your university already has your classes. You only add what it doesn't know: your skills, how you work in a group, past projects and when you're free.</p><a class='button block' href='/signup'>Create account</a>");
  String signIn=panel("Sign in",notice(msg,error)+form("login","",input("account","University ID or email",typed,true)+"<label for='password'>Password</label><input id='password' type='password' name='password' required maxlength='128'><button class='block'>Sign in with university account</button>")+"<p class='demo-note'><b>Demo:</b> university accounts here are simulated. Never enter your real university password.</p>");
  String samples="<section class='profile'><h3>Sample university accounts</h3><p class='muted'>U1001 Alya · U1002 Omar (team leader) · U1003 Sara (other section) · U1004 Noor (other course) · U1005 Layla (first sign-in) · U1006 to U1015 other students. Password <b>demo1234</b>.</p><p class='muted'>Administrator: ADMIN / admin1234.</p></section>";
  return head()+"<div class='landing'><div class='intro'>"+brand()+"<h1>Find a project team that fits you.</h1><p>UniMatch ranks the teams in your own classes by skills, free time, role and work style, and tells you why each one fits.</p></div><div class='doors'>"+(error||!typed.isEmpty()||!msg.isEmpty()?signIn+start:start+signIn)+(PUBLIC?"":samples)+"</div><div class='how'><h2>How it works</h2>"+steps("<b>Your classes are already here.</b> They come from course registration.","<b>Say what you bring.</b> Skills, strengths, past projects, free time and role.","<b>See who fits.</b> Every score is explained, and the leader sees yours too.")+"<footer>"+deviceLabel()+"</footer></div></div></body></html>";
 }
 static String signup(String token,String msg)throws Exception{
  Record x=records.get(token);if(x==null){token=prepareRecord();x=records.get(token);}
  boolean found=x.name!=null;String body;
  if(!found)body="<p class='progress'>Step 1 of 2</p><h1>Find your university record</h1>"+notice(msg,true)+"<p class='muted'>The registrar already has your details. We look them up with your university ID.</p>"+form("lookup","",hidden("record",token)+"<label for='uid'>University ID</label><input id='uid' value='"+x.uid+"' readonly aria-describedby='uid-note'><p id='uid-note' class='muted small'>Invented for this demo. Please don't use your real ID.</p>"+"<label for='name'>First name</label><input id='name' name='name' required maxlength='30' autocomplete='given-name'><p class='muted small'>The real registrar would already know this.</p><button class='block'>Find my record</button>");
  else{StringBuilder c=new StringBuilder();for(String k:x.classes)c.append("<li><b>"+esc(k)+"</b>"+esc(one("SELECT title FROM uni_courses WHERE course="+lit(k.split("-")[0])+" AND section="+lit(k.split("-")[1]))[0])+"</li>");
   body="<p class='progress'>Step 2 of 2</p><h1>We found you, "+esc(x.name)+".</h1>"+notice(msg,true)+"<div class='record'><div class='record-head'><span class='pill'>Registrar record</span></div><dl><div><dt>University ID</dt><dd>"+x.uid+"</dd></div><div><dt>Major</dt><dd>"+esc(x.major)+"</dd></div><div><dt>Year</dt><dd>"+esc(x.year)+"</dd></div></dl><h3>Registered classes</h3><ul class='enrolled'>"+c+"</ul></div><p class='muted'>This record comes from the registrar, so you can't change it here. Set a password to finish your account.</p>"+form("activate","",hidden("record",token)+"<label for='password'>Password</label><input id='password' type='password' name='password' required minlength='8' maxlength='128' autocomplete='new-password'><p class='muted small'>At least 8 characters. Make one up; don't reuse a real one.</p><button class='block'>Create my account</button>");}
  return head()+"<div class='auth'>"+brand()+"<section class='profile'>"+body+"</section><p><a href='/'>Back to sign in</a></p><footer>"+deviceLabel()+"</footer></div></body></html>";
 }
 // A short fingerprint of what this person can see changing: their requests, requests to teams they lead, their teams' members
 // and tasks, the teams in the selected class, and notifications. app.js polls it and refreshes the page when it differs.
 static String[] live(String[] u)throws Exception{
  String id=u[0],mine="(SELECT team FROM members WHERE student="+id+")";
  String[] r=one("SELECT coalesce((SELECT group_concat(id||status) FROM requests WHERE student="+id+" OR team IN (SELECT id FROM teams WHERE leader="+id+")),'')||'/'||(SELECT count(*) FROM members WHERE team IN "+mine+")||'/'||coalesce((SELECT group_concat(id||status||assignee) FROM tasks WHERE team IN "+mine+"),'')||'/'||(SELECT count(*) FROM members JOIN teams ON teams.id=members.team WHERE course="+lit(u[3])+" AND section="+lit(u[4])+")||'/'||(SELECT count(*)||'.'||total(active) FROM teams WHERE course="+lit(u[3])+" AND section="+lit(u[4])+")||'/'||(SELECT count(*)||'.'||total(seen) FROM notifications WHERE student="+id+"),"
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
 static String tags(String[] a){StringBuilder b=new StringBuilder("<div class='tags'>");for(String k:tokens(a[5]))b.append("<span>"+esc(pretty(k))+"</span>");for(String k:tokens(a[6]))b.append("<span class='day'>"+esc(pretty(k))+"</span>");if(!a[8].isBlank())b.append("<span class='day'>"+esc(pretty(a[8]))+"</span>");return b+"</div>";}
 static String avatar(String id,String name){return "<span class='avatar a"+num(id)%6+"' aria-hidden='true'>"+esc(name.isEmpty()?"?":name.substring(0,name.offsetByCodePoints(0,1)).toUpperCase(Locale.ROOT))+"</span>";}
 static List<String[]> people(int tid)throws Exception{return rows("SELECT u.id,u.username,u.name,u.course,u.section,u.skills,u.slots,u.role,u.pref,a.major,a.year,u.bio,u.strengths,u.projects,u.past,u.hours FROM members m JOIN users u ON u.id=m.student JOIN uni_accounts a ON a.uid=u.username JOIN teams t ON t.id=m.team WHERE m.team="+tid+" AND u.active=1 ORDER BY u.id!=t.leader,u.id");}
 // Group-work background: shown to team leaders and on team pages. It does not change the score.
 static String background(String[] m){
  StringBuilder b=new StringBuilder();var facts=new ArrayList<String>();if(!m[13].isBlank())facts.add("Team projects: "+pretty(m[13]).replace(" projects",""));if(!m[15].isBlank())facts.add(pretty(m[15]));
  if(!facts.isEmpty())b.append("<p class='muted small'>"+esc(String.join(" · ",facts))+"</p>");
  if(!m[12].isBlank()){b.append("<div class='tags soft'>");for(String k:tokens(m[12]))b.append("<span>"+esc(pretty(k))+"</span>");b.append("</div>");}
  if(!m[14].isBlank())b.append("<p class='past'><b>Past project:</b> "+esc(m[14])+"</p>");return b.toString();
 }
 static String roster(List<String[]> people,String leader){
  StringBuilder b=new StringBuilder("<div class='people'>");for(var m:people)b.append("<div class='person'>"+avatar(m[0],m[2])+"<div><h3>"+esc(m[2])+(m[0].equals(leader)?" <span class='pill'>Leader</span>":"")+"</h3><p class='muted small'>"+esc(pretty(m[7]))+" · "+esc(m[9])+(m[10].isBlank()?"":" · "+esc(m[10]))+" · "+esc(m[1])+"</p>"+(m[11].isBlank()?"":"<p>"+esc(m[11])+"</p>")+tags(m)+background(m)+"</div></div>");return b+"</div>";
 }
 // --- Why a team fits. The C++ engine sets the points; these sentences say where they came from.
 record Reason(String name,String text,double got,double max){String level(){return got>=max?"ok":got>0?"part":"no";}double lost(){return max-got;}}
 static String a(String noun){return ("aeiou".indexOf(Character.toLowerCase(noun.charAt(0)))>=0?"an ":"a ")+noun;}
 static String style(String pref){return pref.equals("remote")?"working remotely":pref.equals("on campus")?"working on campus":pref;}
 static List<Reason> reasons(String[] u,String[] t,double[] s){return reasons(u,t,s,null);}
 // n is the applicant's name when the team's leader is reading; null when the student is.
 static List<Reason> reasons(String[] u,String[] t,double[] s,String n){
  var need=tokens(t[5]);var hit=tokens(t[5]);hit.retainAll(tokens(u[5]));var miss=tokens(t[5]);miss.removeAll(hit);
  var days=tokens(t[6]);var both=tokens(t[6]);both.retainAll(tokens(u[6]));var off=tokens(t[6]);off.removeAll(both);
  String skills=need.isEmpty()?"No particular skills are required, so this counts in full.":miss.isEmpty()?(n==null?"You have everything they need: ":n+" has everything you need: ")+words(hit)+".":hit.isEmpty()?(n==null?"They need "+words(miss)+", which you haven't listed.":"You need "+words(miss)+", which "+n+" hasn't listed."):(n==null?"You bring "+words(hit)+". They also need ":n+" brings "+words(hit)+". You also need ")+words(miss)+".";
  String time=days.isEmpty()?"No fixed days, so this counts in full.":off.isEmpty()?(n==null?"You're free on all their days: ":n+" is free on all your days: ")+words(both)+".":both.isEmpty()?(n==null?"They meet on "+words(off)+", which you haven't marked as free.":"You meet on "+words(off)+", which "+n+" hasn't marked as free."):"You're both free on "+words(both)+". "+(n==null?"They also meet on ":"You also meet on ")+words(off)+".";
  String role=n==null?(s[2]>0?"They're looking for "+a(t[7])+", the role you chose.":"They're looking for "+a(t[7])+". You chose "+u[7]+"."):(s[2]>0?"You're looking for "+a(t[7])+", the role "+n+" chose.":"You're looking for "+a(t[7])+". "+n+" chose "+u[7]+".");
  String pref=s[3]>0?"You both prefer "+style(t[8])+".":(n==null?"They prefer "+style(t[8])+". You prefer ":"You prefer "+style(t[8])+". "+n+" prefers ")+style(u[8])+".";
  return List.of(new Reason("Skills",skills,s[0],40),new Reason("Schedule",time,s[1],30),new Reason("Role",role,s[2],20),new Reason("Work style",pref,s[3],10));
 }
 static String verdict(double total){return total>=80?"Strong match":total>=60?"Good match":total>=40?"Partial match":"Weak match";}
 static String meters(List<Reason> list){StringBuilder b=new StringBuilder("<div class='meters'>");for(var x:list)b.append("<div><small>"+x.name()+" <b>"+fmt(x.got())+"/"+fmt(x.max())+"</b></small><div class='bar "+x.level()+"'><i style='width:"+fmt(100*x.got()/x.max())+"%'></i></div></div>");return b+"</div>";}
 static String mark(String level){return "<span class='mark "+level+"' aria-hidden='true'>"+(level.equals("ok")?"✓":level.equals("part")?"~":"–")+"</span>";}
 // On a card: the strongest reason to join and the biggest gap.
 static String brief(List<Reason> list){
  var good=list.stream().filter(x->x.got()>0).max(Comparator.comparingDouble(Reason::got));var gap=list.stream().filter(x->x.lost()>0&&(good.isEmpty()||x!=good.get())).max(Comparator.comparingDouble(Reason::lost));
  StringBuilder b=new StringBuilder("<ul class='why'>");good.ifPresent(x->b.append("<li>"+mark(x.level())+esc(x.text())+"</li>"));gap.ifPresent(x->b.append("<li>"+mark(x.level())+esc(x.text())+"</li>"));return b+"</ul>";
 }
 static String explain(List<Reason> list){StringBuilder b=new StringBuilder("<ul class='fit'>");for(var x:list)b.append("<li>"+mark(x.level())+"<div><div class='fit-head'><b>"+x.name()+"</b><span>"+fmt(x.got())+" of "+fmt(x.max())+" points</span></div><div class='bar "+x.level()+"'><i style='width:"+fmt(100*x.got()/x.max())+"%'></i></div><p>"+esc(x.text())+"</p></div></li>");return b+"</ul>";}
 static String joinButton(String[] u,String[] t,int size,String sid)throws Exception{
  int uid=num(u[0]),tid=num(t[0]);if(member(uid,tid))return "<a class='button' href='/?page=workspace&team="+tid+"'>Open workspace</a>";
  var r=one("SELECT status FROM requests WHERE team="+tid+" AND student="+uid);if(r!=null&&!reopenable(r[0]))return "<button disabled>Request "+esc(r[0])+"</button>";
  if(size>=num(t[10]))return "<button disabled>Team is full</button>";
  return (r==null?"":"<p class='muted small'>Previous request "+esc(r[0])+"</p>")+form("join",sid,hidden("team",t[0])+btn(r==null?"Request to join":"Request again"));
 }
 static String places(int size,String cap){int open=num(cap)-size;return size+" of "+cap+" members"+(open>0?" · "+open+(open==1?" place":" places")+" open":" · full");}
 static String teamPage(String[] u,String sid,int tid)throws Exception{
  var t=team(tid);double[] s=t==null?null:eligible(u,t);require(t!=null&&t[11].equals("1")&&(s!=null||member(num(u[0]),tid)),"This team is not in one of your classes.");
  var people=people(tid);boolean inside=member(num(u[0]),tid);StringBuilder need=new StringBuilder();
  for(String k:tokens(t[5])){var who=people.stream().filter(m->tokens(m[5]).contains(k)).map(m->m[2]).toList();need.append("<li>"+mark(who.isEmpty()?"no":"ok")+"<b>"+esc(pretty(k))+"</b> "+(who.isEmpty()?"still needed":"covered by "+esc(String.join(", ",who)))+"</li>");}
  String about=panel("About this team","<dl class='facts'><div><dt>Looking for</dt><dd>"+esc(pretty(t[7]))+"</dd></div><div><dt>Meets</dt><dd>"+esc(t[12].isBlank()?words(tokens(t[6])):t[12])+"</dd></div><div><dt>Work style</dt><dd>"+esc(pretty(t[8]))+"</dd></div><div><dt>Size</dt><dd>"+places(people.size(),t[10])+"</dd></div></dl><h3>Skills the project needs</h3><ul class='why'>"+(need.length()==0?"<li>No particular skills.</li>":need)+"</ul>");
  String fit="";if(!inside&&s!=null){double total=Arrays.stream(s).sum();var list=reasons(u,t,s);var miss=tokens(t[5]);miss.removeAll(tokens(u[5]));
   fit=panel(total>=60?"Why this team fits you":"How this team fits you","<div class='fit-total'><div class='score'>"+fmt(total)+"%</div><div><b>"+verdict(total)+"</b><p class='muted small'>Skills 40, schedule 30, role 20 and work style 10 make 100.</p></div></div>"+explain(list)+(miss.isEmpty()?"":"<p class='tip'>Do you know "+esc(words(miss))+"? <a href='/?page=profile'>Add "+(miss.size()>1?"them":"it")+" to your profile</a> and this score rises by "+fmt(40.0*miss.size()/tokens(t[5]).size())+" points.</p>"));}
  return "<p><a href='/'>‹ All teams</a></p><div class='hero'><span>"+esc(t[3]+"-"+t[4])+"</span><h1>"+esc(t[1])+"</h1><p>"+esc(t[2])+"</p><div class='hero-action'>"+joinButton(u,t,people.size(),sid)+"</div></div><div class='"+(fit.isEmpty()?"":"columns")+"'>"+fit+about+"</div>"+panel("Team members",roster(people,t[9]));
 }
 static final int STEPS=5;
 static String setup(String[] u,String sid,int step)throws Exception{
  String[] title={"What can you do?","How are you in a team?","Have you done projects before?","When are you free?","How do you like to work?"};step=Math.max(1,Math.min(STEPS,step));
  StringBuilder c=new StringBuilder();for(var k:classes(u[1]))c.append("<span>"+esc(k[0]+"-"+k[1])+"</span>");
  String body=switch(step){
   case 1->skillPicker("Pick your skills","Technical and academic skills are worth 40 of the 100 points in every match.",u[5]);
   case 2->strengthPicker("Pick what sounds like you in a group project","Team leaders see these next to your score.",u[12]);
   case 3->select("projects","University team projects you've done",PROJECTS,u[13].isBlank()?"none":u[13])+area("past","Describe one past project: what it was and what you did (optional)",u[14],false);
   case 4->dayPicker("Pick your free days","Shared days are worth 30 points.",u[6])+select("hours","Hours a week you can give a project",HOURS,u[15].isBlank()?"5-8":u[15]);
   default->select("role","The role you want (20 points)",ROLES,u[7])+select("pref","Where you like to work (10 points)",PREFS,u[8])+area("bio","A line about you (optional). Team leaders see it.",u[11],false);};
  return "<div class='setup'><p class='progress'>Profile step "+step+" of "+STEPS+"</p><div class='bar'><i style='width:"+(step*100/STEPS)+"%'></i></div><section class='profile'><h1>"+title[step-1]+"</h1>"+form("setup",sid,hidden("step",String.valueOf(step))+"<div class='formgrid'>"+body+"</div><div class='actions'>"+(step>1?"<a class='button secondary' href='/?page=setup&step="+(step-1)+"'>Back</a>":"")+btn(step<STEPS?"Continue":"Show my matches")+"</div>")+"</section><section class='profile from-registrar'><b>Already on your profile, from the registrar</b><div class='tags'>"+c+"</div></section></div>";
 }
 static String fmt(double n){return String.format(Locale.ROOT,"%.0f",n);}
 record Match(String[] t,double[] score){double total(){return Arrays.stream(score).sum();}}
 static String discover(String[] u,String sid)throws Exception{
  int uid=num(u[0]);List<Match> list=new ArrayList<>();
  for(var t:rows("SELECT "+TEAM+" FROM teams WHERE active=1")){
   int tid=num(t[0]);if(member(uid,tid)||count("SELECT count(*) FROM members WHERE team="+tid)>=num(t[10]))continue;
   double[] s=score(u,t);if(s!=null)list.add(new Match(t,s));
  }list.sort(Comparator.comparingDouble(Match::total).reversed());
  String best=list.isEmpty()?"–":fmt(list.get(0).total())+"%";boolean bare=u[5].isBlank()||u[6].isBlank();
  StringBuilder b=new StringBuilder("<div class='hero'><span>YOUR NEXT GREAT PROJECT STARTS HERE</span><h1>Find your team, "+esc(u[2])+".</h1><p>Teams in your own classes, ranked by how well they fit your skills, free days, role and work style.</p></div>"+(bare&&!isAdmin(u)?"<div class='notice nudge'>Your profile has no "+(u[5].isBlank()?"skills":"free days")+" yet, so scores are lower than they should be. <a href='/?page=setup'>Finish your profile</a></div>":"")+"<div class='section'><h2>My classes</h2><span class='pill'>From registration</span></div><p class='muted'>Choose a class to see its teams.</p>"+classPicker(u,sid)+"<div class='stats'><div class='stat'><small>Selected class</small><strong>"+esc(u[3]+"-"+u[4])+"</strong></div><div class='stat'><small>Teams with space</small><strong>"+list.size()+"</strong></div><div class='stat'><small>Best match</small><strong>"+best+"</strong></div></div><div class='section'><h2>Recommended teams</h2><span class='pill'>Same section only</span></div><label for='team-search'>Search recommended teams</label><input id='team-search' type='search' placeholder='Search team names or skills'><p id='search-count' class='muted small' aria-live='polite'></p>");
  if(list.isEmpty())b.append("<div class='empty'><h3>No eligible teams</h3><p class='muted'>Teams in other sections or courses are hidden. You could start the first one here.</p><a class='button' href='/?page=teams'>Create a team</a></div>");
  for(var m:list){var t=m.t();var people=people(num(t[0]));var why=reasons(u,t,m.score());StringBuilder faces=new StringBuilder();for(var p:people)faces.append(avatar(p[0],p[2]));
   b.append("<article class='match-card'><div><h3><a href='/?page=team&team="+t[0]+"'>"+esc(t[1])+"</a></h3><p>"+esc(t[2])+"</p><div class='faces'><div>"+faces+"</div><span class='muted small'>"+esc(String.join(", ",people.stream().map(p->p[2]).toList()))+" · "+places(people.size(),t[10])+"</span></div><h4>"+(m.total()>=60?"Why it fits you":"How it fits you")+"</h4>"+brief(why)+meters(why)+"</div><div class='side'><div class='total'><div class='score'>"+fmt(m.total())+"%</div><div><b>"+verdict(m.total())+"</b><p class='muted small'>Seeking "+esc(a(t[7]))+"</p></div></div><div class='do'><a class='button secondary' href='/?page=team&team="+t[0]+"'>View team</a>"+joinButton(u,t,people.size(),sid)+"</div></div></article>");}
  return b+panel("My requests",requestList(u,sid,false));
 }
 static String requestList(String[] u,String sid,boolean actions)throws Exception{
  StringBuilder b=new StringBuilder();for(var r:rows("SELECT requests.id,teams.title,requests.status,teams.course||'-'||teams.section,teams.id,teams.active FROM requests JOIN teams ON teams.id=requests.team WHERE student="+u[0]+" ORDER BY requests.id DESC")){
   b.append("<div class='rowline'>"+esc(r[1])+" ("+esc(r[3])+") · <span class='status'>"+esc(r[2])+"</span>");if(r[2].equals("accepted")&&r[5].equals("1"))b.append(" · <a href='/?page=workspace&team="+r[4]+"'>Open workspace</a>");
   if(actions&&r[2].equals("pending"))b.append(form("cancel",sid,hidden("request",r[0])+btn("Cancel request")));b.append("</div>");}
  return b.length()==0?"<p class='muted'>No requests yet.</p>":b.toString();
 }
 static String profile(String[] u,String sid)throws Exception{
  StringBuilder list=new StringBuilder();for(var c:classes(u[1]))list.append("<span>"+esc(c[0]+"-"+c[1]+" "+c[2])+"</span>");var account=one("SELECT email,major,year FROM uni_accounts WHERE uid="+lit(u[1]));
  return panel("University record","<p class='muted'>Read from the registrar. It cannot be edited here.</p><div class='person'>"+avatar(u[0],u[2])+"<div><h3>"+esc(u[2])+"</h3><p class='muted'>"+esc(u[1])+" · "+esc(account[0])+(account[1].isBlank()?"":"<br>"+esc(account[1])+" · "+esc(account[2]))+"</p></div></div><h3>Registered classes</h3><div class='tags'>"+(list.length()==0?"None":list)+"</div>")
   +panel("Matching profile","<p class='muted'>Skills, free days, role and work style decide your scores. Your strengths, past projects and hours help team leaders choose.</p>"+form("profile",sid,"<div class='formgrid'>"+skillPicker("Skills","Worth 40 points",u[5])+strengthPicker("Strengths in group projects","Team leaders see these",u[12])+select("projects","University team projects you've done",PROJECTS,u[13].isBlank()?"none":u[13])+select("hours","Hours a week you can give a project",HOURS,u[15].isBlank()?"5-8":u[15])+area("past","Describe one past project (optional)",u[14],false)+dayPicker("Free days","Worth 30 points",u[6])+select("role","Preferred role (20 points)",ROLES,u[7])+select("pref","Work style (10 points)",PREFS,u[8])+area("bio","A line about you. Team leaders see it.",u[11],false)+"</div><p>"+btn("Save profile")+"</p>"));
 }
 static String teams(String[] u,String sid)throws Exception{
  StringBuilder options=new StringBuilder();for(var c:classes(u[1]))options.append("<option value='"+esc(c[0]+"-"+c[1])+"'"+(c[0].equals(u[3])&&c[1].equals(u[4])?" selected":"")+">"+esc(c[0]+"-"+c[1]+" "+c[2])+"</option>");
  String create=form("create",sid,"<div class='formgrid'><div><label for='class'>Class</label><select id='class' name='class'>"+options+"</select></div>"+input("title","Team name","",true)+area("description","What is the project?","",true)+skillPicker("Skills the project needs","Students who have these score higher.","")+dayPicker("Days you will meet","","")+select("role","Who are you looking for?",ROLES,"developer")+select("pref","Work style",PREFS,"remote")+input("meets","Meeting details (e.g. Sunday at 6 pm, online)","",false)+"<div><label for='capacity'>Capacity (including leader)</label><input type='number' id='capacity' name='capacity' min='2' max='10' value='4' required></div></div><p>"+btn("Create team")+"</p>");
  StringBuilder list=new StringBuilder();for(var t:rows("SELECT teams.id,title,meets,course||'-'||section FROM teams JOIN members ON members.team=teams.id WHERE members.student="+u[0]+" AND teams.active=1")){
   list.append("<div class='rowline'><div class='itemhead'><div><h3>"+esc(t[1])+"</h3><p class='muted'>"+esc(t[3])+" · "+esc(t[2])+"</p></div><a class='button' href='/?page=workspace&team="+t[0]+"'>Open workspace</a></div></div>");}
  return panel("My teams",list.length()==0?"<p class='muted'>You have not joined a team yet.</p>":list.toString())+panel("Create a team","<p class='muted'>Only students registered in the class you choose can find it.</p>"+create);
 }
 static String workspace(String[] u,String sid,int tid)throws Exception{
  int uid=num(u[0]);var t=team(tid);require(t!=null&&t[11].equals("1")&&member(uid,tid),"This workspace is not available to your account.");boolean leader=t[9].equals(u[0]);
  var people=people(tid);StringBuilder opts=new StringBuilder();for(var m:people)opts.append("<option value='"+m[0]+"'>"+esc(m[2])+"</option>");
  // Waiting applicants first, best match at the top; answered requests follow.
  record Applicant(String[] r,String[] user,double[] score){boolean waiting(){return r[1].equals("pending");}double total(){return score==null?-1:Arrays.stream(score).sum();}}
  List<Applicant> applicants=new ArrayList<>();if(leader)for(var r:rows("SELECT id,status,student FROM requests WHERE team="+tid+" ORDER BY id DESC")){String[] a=user(num(r[2]));applicants.add(new Applicant(r,a,eligible(a,t)));}
  applicants.sort(Comparator.comparing(Applicant::waiting).thenComparingDouble(Applicant::total).reversed());
  StringBuilder req=new StringBuilder();boolean best=true;
  for(var a:applicants){var s=a.score();
   req.append("<div class='rowline applicant'><div>"+avatar(a.user()[0],a.user()[2])+"<b>"+esc(a.user()[2])+"</b> · "+esc(a.user()[1])+" · <a href='/?page=student&request="+a.r()[0]+"'>View profile</a> · <span class='status'>"+esc(a.r()[1])+"</span>"+(best&&a.waiting()&&s!=null?" <span class='pill'>Best match</span>":"")+(a.waiting()?(a.user()[11].isBlank()?"":"<p>"+esc(a.user()[11])+"</p>")+tags(a.user())+background(a.user())+(s==null?"<p class='muted small'>No longer registered in this class.</p>":meters(reasons(a.user(),t,s))):"")+"</div>");
   if(a.waiting())req.append("<div><div class='score'>"+(s==null?"–":fmt(a.total())+"%")+"</div><div class='actions'>"+form("approve",sid,hidden("request",a.r()[0])+btn("Accept"))+form("reject",sid,hidden("request",a.r()[0])+btn("Reject"))+"</div></div>");
   req.append("</div>");best=false;}
  StringBuilder tasks=new StringBuilder();for(var r:rows("SELECT tasks.id,title,due,users.name,status,assignee FROM tasks JOIN users ON users.id=tasks.assignee WHERE team="+tid+" ORDER BY due,tasks.id")){
   tasks.append("<div class='rowline'><h3>"+esc(r[1])+"</h3><p class='muted'>Due "+esc(r[2])+" · "+esc(r[3])+" · <span class='task "+(r[4].equals("Done")?"ok":r[4].equals("To do")?"no":"part")+"'>"+esc(r[4])+"</span></p>");
   if(leader||r[5].equals(u[0]))tasks.append(form("taskstatus",sid,hidden("task",r[0])+"<label>Status</label><select name='status'>"+Arrays.stream(new String[]{"To do","In progress","Done"}).map(s->"<option"+(s.equals(r[4])?" selected":"")+">"+s+"</option>").reduce("",String::concat)+"</select><p>"+btn("Update status")+"</p>"));tasks.append("</div>");}
  String add=leader?form("task",sid,hidden("team",String.valueOf(tid))+"<div class='formgrid'>"+input("title","Task title","",true)+"<div><label>Deadline</label><input type='date' name='due' min='"+java.time.LocalDate.now()+"' required></div><div><label>Assign to</label><select name='assignee'>"+opts+"</select></div></div><p>"+btn("Add task")+"</p>"):"";
  int all=count("SELECT count(*) FROM tasks WHERE team="+tid),done=count("SELECT count(*) FROM tasks WHERE team="+tid+" AND status='Done'");
  return "<div class='hero'><span>"+esc(t[3]+"-"+t[4])+"</span><h1>"+esc(t[1])+"</h1><p>"+esc(t[2])+"</p></div><div class='stats'><div class='stat'><small>Members</small><strong>"+people.size()+" of "+t[10]+"</strong></div><div class='stat'><small>Tasks done</small><strong>"+done+" of "+all+"</strong><div class='bar'><i style='width:"+(all==0?0:100*done/all)+"%'></i></div></div><div class='stat'><small>Meets</small><b>"+esc(t[12].isBlank()?words(tokens(t[6])):t[12])+"</b></div></div>"+panel("Team members",roster(people,t[9]))+(leader?panel("Join requests",req.length()==0?"<p class='muted'>No requests.</p>":"<p class='muted'>Ranked by compatibility with this team.</p>"+req):"")+panel("Project tasks", (tasks.length()==0?"<p class='muted'>No tasks yet.</p>":tasks.toString())+add);
 }
 // An applicant's profile, for the leader of the team they asked to join.
 static String student(String[] u,String sid,int rid)throws Exception{
  var r=one("SELECT team,student,status FROM requests WHERE id="+rid);var t=r==null?null:team(num(r[0]));
  require(t!=null&&t[9].equals(u[0])&&t[11].equals("1"),"Only this team's leader can see this profile.");
  var a=user(num(r[1]));var acc=one("SELECT major,year FROM uni_accounts WHERE uid="+lit(a[1]));double[] s=eligible(a,t);
  String fit=s==null?"<p class='muted'>No longer registered in this class.</p>":"<div class='fit-total'><div class='score'>"+fmt(Arrays.stream(s).sum())+"%</div><div><b>"+verdict(Arrays.stream(s).sum())+"</b><p class='muted small'>Compatibility with "+esc(t[1])+"</p></div></div>"+explain(reasons(a,t,s,a[2]));
  String acts=r[2].equals("pending")?"<div class='actions'>"+form("approve",sid,hidden("request",String.valueOf(rid))+hidden("back","student")+btn("Accept"))+form("reject",sid,hidden("request",String.valueOf(rid))+hidden("back","student")+btn("Reject"))+"</div>":"<p>Request <span class='status'>"+esc(r[2])+"</span>.</p>";
  return "<p><a href='/?page=notifications'>‹ Notifications</a> · <a href='/?page=workspace&team="+t[0]+"'>"+esc(t[1])+" workspace</a></p>"
   +panel(avatar(a[0],a[2])+esc(a[2]),"<p class='muted'>"+esc(a[1])+(acc==null?"":" · "+esc(acc[0])+" · "+esc(acc[1]))+" · wants to be "+esc(a(pretty(a[7]).toLowerCase(Locale.ROOT)))+"</p>"+(a[11].isBlank()?"":"<p>"+esc(a[11])+"</p>")+tags(a)+background(a)+acts)
   +panel("Fit with "+esc(t[1]),fit);
 }
 static String notifications(String[] u,String sid)throws Exception{
  StringBuilder b=new StringBuilder();
  for(var r:rows("SELECT n.message,n.seen,coalesce(q.id,0),coalesce(q.status,''),coalesce(q.student,0),coalesce(t.id,0),coalesce(t.leader,0),coalesce(t.active,0) FROM notifications n LEFT JOIN requests q ON q.id=n.request LEFT JOIN teams t ON t.id=q.team WHERE n.student="+u[0]+" ORDER BY n.id DESC")){
   String acts="";boolean live=r[7].equals("1");
   if(live&&r[6].equals(u[0])&&!r[4].equals(u[0])){ // the leader's alert about someone asking to join
    acts="<a class='button secondary' href='/?page=student&request="+r[2]+"'>View profile</a>"+(r[3].equals("pending")?form("approve",sid,hidden("request",r[2])+hidden("back","notifications")+btn("Accept"))+form("reject",sid,hidden("request",r[2])+hidden("back","notifications")+btn("Reject")):"<span class='status'>"+esc(pretty(r[3]))+"</span>");}
   else if(live&&r[4].equals(u[0])&&r[3].equals("accepted")&&member(num(u[0]),num(r[5])))acts="<a class='button' href='/?page=team&team="+r[5]+"'>View team</a>";
   b.append("<div class='rowline note'><div>"+(r[1].equals("0")?"<span class='pill'>New</span> ":"")+esc(r[0])+"</div>"+(acts.isEmpty()?"":"<div class='actions'>"+acts+"</div>")+"</div>");}
  StringBuilder due=new StringBuilder();for(var r:rows("SELECT tasks.title,tasks.due FROM tasks JOIN teams ON teams.id=tasks.team WHERE assignee="+u[0]+" AND tasks.status!='Done' AND teams.active=1 AND due<=date('now','+3 days') ORDER BY due"))due.append("<div class='rowline'>"+esc(r[0])+" · Due "+esc(r[1])+"</div>");
  return (due.length()==0?"":panel("Upcoming or overdue tasks",due.toString()))+panel("Notifications",(b.length()==0?"<p class='muted'>No notifications yet.</p>":b.toString())+form("read",sid,btn("Mark all as read")));
 }
 static String admin(String[] u,String sid)throws Exception{
  require(isAdmin(u),"Administrator access required.");StringBuilder b=new StringBuilder();for(var r:rows("SELECT id,username,name,(SELECT group_concat(course||'-'||section,', ') FROM uni_enrollments WHERE uid=users.username),'',admin,active FROM users ORDER BY id")){
   b.append("<div class='rowline itemhead'><span>"+esc(r[2])+" · "+esc(r[1])+" · "+(r[3].isEmpty()?"Staff":esc(r[3]))+" · "+(r[6].equals("1")?"Active":"Disabled")+"</span>");
   if(!r[5].equals("1"))b.append(form("toggleuser",sid,hidden("user",r[0])+btn(r[6].equals("1")?"Disable":"Enable")));b.append("</div>");}
  StringBuilder t=new StringBuilder();for(var r:rows("SELECT id,title,course,section,active FROM teams ORDER BY id"))t.append("<div class='rowline itemhead'><span>"+esc(r[1])+" · "+esc(r[2])+"-"+esc(r[3])+"</span>"+form("toggleteam",sid,hidden("team",r[0])+btn(r[4].equals("1")?"Archive":"Restore"))+"</div>");
  StringBuilder n=new StringBuilder("<div class='stats four'>");for(var k:new String[][]{{"Students","SELECT count(*) FROM users WHERE admin=0"},{"Active teams","SELECT count(*) FROM teams WHERE active=1"},{"Waiting requests","SELECT count(*) FROM requests WHERE status='pending'"},{"Open tasks","SELECT count(*) FROM tasks WHERE status!='Done'"}})n.append("<div class='stat'><small>"+k[0]+"</small><strong>"+count(k[1])+"</strong></div>");
  return n+"</div>"+panel("Manage users",b.toString())+panel("Manage teams",t.toString());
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
   startSession(x,sid,num(r[0]));return first?message("/?page=setup","Welcome, "+a[2]+". The registrar already had your classes. A few quick questions and you can see your matches."):a[3].equals("1")?"/?page=admin":"/";
  }
  if(act.equals("lookup")){Record k=records.get(val(f,"record"));require(k!=null,"That took too long. Here is a new ID.");k.name=field(f,"name",30);return "/signup?record="+url(val(f,"record"));}
  if(act.equals("activate")){
   Record k=records.get(val(f,"record"));require(k!=null&&k.name!=null,"That took too long. Here is a new ID.");String pass=val(f,"password");require(pass.length()>=8&&pass.length()<=128,"Use at least 8 characters for the password.");
   int id=activate(k,pass);records.remove(val(f,"record"));startSession(x,sid,id);return message("/?page=setup","Account created. Your ID is "+k.uid+". The registrar already had your "+k.classes.size()+" classes.");
  }
  require(u!=null&&sid.equals(val(f,"csrf")),"Please sign in again.");
  if(act.equals("logout")){sessions.remove(sid);if(SIMULATE&&u[1].matches("U10[0-9][0-9]"))for(var r:rows("SELECT r.team,r.student FROM requests r JOIN teams t ON t.id=r.team WHERE t.leader="+uid+" AND r.status='pending' ORDER BY r.id"))leaderAnswers(num(r[0]),num(r[1]));x.getResponseHeaders().add("Set-Cookie","UM=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0");return "/";}
  synchronized(WRITE){return change(act,f,u,uid);}
 }
 // Everything that changes data runs one at a time, so two people cannot take the last place in a team.
 static String change(String act,Map<String,String> f,String[] u,int uid)throws Exception{
  switch(act){
   case "profile":
    sql("UPDATE users SET skills="+lit(list(f,"skills"))+", slots="+lit(list(f,"slots"))+", role="+lit(field(f,"role",100))+", pref="+lit(field(f,"pref",100))+", bio="+lit(optional(f,"bio",200))+", strengths="+lit(f.containsKey("strengths")||f.containsKey("projects")?list(f,"strengths"):u[12])+", projects="+lit(val(f,"projects").isEmpty()?u[13]:choice(f,"projects",PROJECTS))+", past="+lit(f.containsKey("past")?optional(f,"past",200):u[14])+", hours="+lit(val(f,"hours").isEmpty()?u[15]:choice(f,"hours",HOURS))+" WHERE id="+uid);return message("/?page=profile","Profile saved.");
   case "setup":{
    int step=num(val(f,"step"));require(step>=1&&step<=STEPS,"Unknown step.");
    sql("UPDATE users SET "+switch(step){case 1->"skills="+lit(list(f,"skills"));case 2->"strengths="+lit(list(f,"strengths"));case 3->"projects="+lit(choice(f,"projects",PROJECTS))+",past="+lit(optional(f,"past",200));case 4->"slots="+lit(list(f,"slots"))+",hours="+lit(choice(f,"hours",HOURS));default->"role="+lit(field(f,"role",100))+",pref="+lit(field(f,"pref",100))+",bio="+lit(optional(f,"bio",200));}+" WHERE id="+uid);
    return step<STEPS?"/?page=setup&step="+(step+1):message("/","Your profile is ready. Here are your matches.");}
   case "class":{
    String[] c=val(f,"class").split("-",2);require(c.length==2&&inClass(u,c[0],c[1])!=null,"You are not registered in that class.");
    sql("UPDATE users SET course="+lit(c[0])+",section="+lit(c[1])+" WHERE id="+uid);return "/";}
   case "create":{
    String[] c=val(f,"class").split("-",2);require(c.length==2&&inClass(u,c[0],c[1])!=null,"You are not registered in that class.");
    int cap=num(val(f,"capacity"));require(cap>=2&&cap<=10,"Capacity must be between 2 and 10.");
    String[] values={field(f,"title",60),field(f,"description",200),c[0],c[1],list(f,"skills"),list(f,"slots"),field(f,"role",100),field(f,"pref",100),optional(f,"meets",100)};
    sql("BEGIN;INSERT INTO teams(title,description,course,section,skills,slots,role,pref,meets,leader,capacity) VALUES("+String.join(",",Arrays.stream(values).map(UniMatch::lit).toList())+","+uid+","+cap+");INSERT INTO members VALUES(last_insert_rowid(),"+uid+");COMMIT;");int made=num(one("SELECT max(id) FROM teams WHERE leader="+uid)[0]);
    if(SIMULATE){classmateApplies(made,true);classmateApplies(made,false);return message("/?page=workspace&team="+made,"Team created. Classmates in this class will start asking to join in a few seconds.");}
    return message("/?page=teams","Team created.");}
   case "join":{
    int tid=num(val(f,"team"));var t=team(tid);require(t!=null&&t[11].equals("1")&&eligible(u,t)!=null&&!member(uid,tid),"Team is not eligible.");require(count("SELECT count(*) FROM members WHERE team="+tid)<num(t[10]),"Team is full.");var old=one("SELECT id,status FROM requests WHERE team="+tid+" AND student="+uid);require(old==null||reopenable(old[1]),"Request already exists.");
    sql("BEGIN;"+(old==null?"INSERT INTO requests(team,student,status) VALUES("+tid+","+uid+",'pending');":"UPDATE requests SET status='pending' WHERE id="+old[0]+";")+alert(t[9],u[2]+" requested to join "+t[1],"(SELECT id FROM requests WHERE team="+tid+" AND student="+uid+")")+"COMMIT;");
    if(sampleLeader(t)){leaderAnswers(tid,uid);return message("/?page=requests","Request submitted (pending). "+user(num(t[9]))[2]+" usually answers within a few seconds.");}
    return message("/","Request submitted (pending).");}
   case "cancel":{
    int rid=num(val(f,"request"));require(one("SELECT id FROM requests WHERE id="+rid+" AND student="+uid+" AND status='pending'")!=null,"Request cannot be cancelled.");sql("UPDATE requests SET status='cancelled' WHERE id="+rid);return message("/?page=requests","Request cancelled.");}
   case "approve":case "reject":{
    int rid=num(val(f,"request"));var r=one("SELECT team,student,status FROM requests WHERE id="+rid);require(r!=null&&r[2].equals("pending"),"Request is no longer pending.");int tid=num(r[0]);var t=team(tid);var applicant=user(num(r[1]));require(t!=null&&t[9].equals(u[0])&&t[11].equals("1"),"Only this team's leader may review requests.");
    if(act.equals("approve")){require(applicant!=null&&applicant[10].equals("1")&&eligible(applicant,t)!=null,"Applicant is not eligible.");require(count("SELECT count(*) FROM members WHERE team="+tid)<num(t[10]),"Team is full.");}
    String status=act.equals("approve")?"accepted":"rejected";
    sql("BEGIN;UPDATE requests SET status="+lit(status)+" WHERE id="+rid+";"+(act.equals("approve")?"INSERT INTO members VALUES("+tid+","+r[1]+");":"")+alert(r[1],"Your request for "+t[1]+" was "+status,String.valueOf(rid))+"COMMIT;");String back=val(f,"back");
    return message(back.equals("notifications")?"/?page=notifications":back.equals("student")?"/?page=student&request="+rid:"/?page=workspace&team="+tid,"Request "+status+".");}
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

 // --- Simulated classmates. The audience is too small to fill a class, so the demo plays the other side of each request:
 // a sample team's leader answers a join request after a few seconds, and a student who starts a team soon hears from classmates.
 // A sample leader who is signed in for real (Omar, during the live demo) is never answered for.
 static final boolean SIMULATE=!"0".equals(System.getenv("UNIMATCH_SIMULATE"));
 static final long SIM_MS=1000L*Long.parseLong(Optional.ofNullable(System.getenv("UNIMATCH_SIM_SECONDS")).orElse("6"));
 static final java.util.concurrent.ScheduledExecutorService SIM=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"classmates");t.setDaemon(true);return t;});
 static void later(long ms,java.util.concurrent.Callable<?> job){if(SIMULATE)SIM.schedule(()->{try{synchronized(WRITE){job.call();}}catch(Exception e){e.printStackTrace();}},ms,java.util.concurrent.TimeUnit.MILLISECONDS);}
 static boolean sampleLeader(String[] t)throws Exception{String[] l=one("SELECT username FROM users WHERE id="+t[9]);return SIMULATE&&l!=null&&l[0].matches("U10[0-9][0-9]")&&!sessions.containsValue(num(t[9]));}
 static void leaderAnswers(int tid,int student){
  later(SIM_MS,()->{
   var t=team(tid);if(t==null||!t[11].equals("1")||!sampleLeader(t))return null;
   var r=one("SELECT id FROM requests WHERE team="+tid+" AND student="+student+" AND status='pending'");if(r==null)return null;
   var a=user(student);if(a==null||!a[10].equals("1")||eligible(a,t)==null)return null;
   boolean room=count("SELECT count(*) FROM members WHERE team="+tid)<num(t[10]);String leader=user(num(t[9]))[2];
   sql("BEGIN;UPDATE requests SET status="+lit(room?"accepted":"rejected")+" WHERE id="+r[0]+";"+(room?"INSERT INTO members VALUES("+tid+","+student+");":"")
    +alert(String.valueOf(student),room?"You're in! "+leader+" accepted your request for "+t[1]+".":"Your request for "+t[1]+" was rejected: the team filled up. Try another team.",r[0])+"COMMIT;");
   return null;});
 }
 static final String[] FIRST={"Hamad","Fatma","Abdullah","Shahad","Yaqoub","Maryam","Talal","Ghadeer","Nasser","Dalal","Hussain","Aisha","Mishari","Rawan","Saud","Noura"};
 static final String[] PAST={"Built a small budgeting app for a class and wrote its tests.","Ran the survey and wrote the findings for a marketing project.","Designed the screens for a club's event app.","Set up the database for a library booking project.","Presented our final project to a panel of instructors.","Kept the team's schedule and meeting notes for a semester project."};
 static String some(String[] pool,int min,int max){var x=new ArrayList<>(List.of(pool));Collections.shuffle(x,RANDOM);return String.join(",",x.subList(0,Math.min(x.size(),min+RANDOM.nextInt(max-min+1))));}
 // A classmate in the team's class asks to join. The first one fits the team well; the next is a weaker fit, so the ranking shows.
 static void classmateApplies(int tid,boolean strong){
  later(SIM_MS*(strong?1:2)+RANDOM.nextInt(2000),()->{
   var t=team(tid);if(t==null||!t[11].equals("1")||count("SELECT count(*) FROM members WHERE team="+tid)>=num(t[10]))return null;
   String uid;do uid="U"+(2000+RANDOM.nextInt(8000));while(taken(uid));
   var used=new HashSet<String>();for(var n:rows("SELECT u.name FROM requests r JOIN users u ON u.id=r.student WHERE r.team="+tid))used.add(n[0]);
   String name;do name=pick(FIRST);while(used.contains(name)&&used.size()<FIRST.length);
   var needs=new ArrayList<>(tokens(t[5]));Collections.shuffle(needs,RANDOM);var days=new ArrayList<>(tokens(t[6]));
   var skills=new LinkedHashSet<String>(strong?needs:needs.subList(0,Math.min(1,needs.size())));if(!strong||skills.isEmpty())skills.add(pick(SKILLS));if(!strong)skills.add(pick(ACADEMIC));
   var slots=new LinkedHashSet<String>(strong?days:days.subList(0,Math.min(1,days.size())));slots.add(pick(DAYS));
   String major=MAJORS.entrySet().stream().filter(e->List.of(e.getValue()).contains(t[3]+"-"+t[4])).map(Map.Entry::getKey).findFirst().orElse(pick(MAJORS.keySet().toArray(String[]::new)));
   String role=strong?t[7]:pick(ROLES),pref=strong?t[8]:pick(PREFS);
   sql("BEGIN;"+uniAccount(uid,name,major,pick("Sophomore","Junior","Senior"),"!classmate:"+tok(),false)+enroll(uid,t[3]+"-"+t[4])
    +addUser(uid,name,t[3]+"-"+t[4],String.join(",",skills),String.join(",",slots),role,pref,strong?"Saw your team and it lines up with my skills and free days.":"Still looking for a team in this class.",false)
    +extras(uid,some(STRENGTHS,2,3),strong?pick("3-5","6+"):pick("none","1-2"),strong?pick(PAST):"","5-8")
    +"INSERT INTO requests(team,student,status) VALUES("+tid+","+idOf(uid)+",'pending');"+alert(t[9],name+" requested to join "+t[1],"last_insert_rowid()")+"COMMIT;");
   return null;});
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
   if(u==null&&path.equals("/signup")){send(x,200,"text/html",signup(q.getOrDefault("record",""),""));return;}
   if(u==null){send(x,200,"text/html",auth(q.getOrDefault("msg",""),false,""));return;}
   String page=q.getOrDefault("page","discover"),top=mainHead(u,page,sid);String content=switch(page){case "discover"->discover(u,sid);case "profile"->profile(u,sid);case "requests"->panel("My requests",requestList(u,sid,true));case "teams"->teams(u,sid);case "workspace"->workspace(u,sid,num(q.get("team")));case "team"->teamPage(u,sid,num(q.get("team")));case "setup"->setup(u,sid,num(q.getOrDefault("step","1")));case "notifications"->notifications(u,sid);case "student"->student(u,sid,num(q.get("request")));case "admin"->admin(u,sid);default->throw new IllegalArgumentException("Page not found.");};
   send(x,200,"text/html",top+notice(q.getOrDefault("msg",""),false)+content+"<footer>UniMatch · Academic demonstration. Use sample data only.<br>"+deviceLabel()+"</footer></main></body></html>");
  }catch(IllegalArgumentException e){try{if(u==null&&(act.equals("lookup")||act.equals("activate")))send(x,400,"text/html",signup(val(f,"record"),e.getMessage()));else if(u==null)send(x,400,"text/html",auth(e.getMessage(),true,val(f,"account")));else send(x,400,"text/html",mainHead(u,"discover",sid)+notice(e.getMessage(),true)+"<a class='button' href='/'>Back to dashboard</a></main></body></html>");}catch(Exception err){send(x,400,"text/plain","Request rejected.");}}
  catch(Exception e){e.printStackTrace();send(x,500,"text/plain","Application error. See server terminal.");}
 }
 public static void main(String[] args)throws Exception{
  System.setProperty("sun.net.httpserver.nodelay","true");System.setProperty("sun.net.httpserver.maxReqTime","20");
  init();String hostPort=System.getenv("PORT");int port=args.length>0?Integer.parseInt(args[0]):PUBLIC&&hostPort!=null?Integer.parseInt(hostPort):18765;
  HttpServer server=HttpServer.create(new InetSocketAddress(PUBLIC?"0.0.0.0":"127.0.0.1",port),100);server.createContext("/",UniMatch::handle);
  server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(64));server.start();System.out.println("UniMatch running at http://127.0.0.1:"+port+" — Ctrl+C to stop.");
 }
}
