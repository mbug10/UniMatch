UNIMATCH — Java + C++ academic demonstration
============================================
Runs on your own computer, or on a web host so phones can open it too.

QUICK START: WINDOWS 10/11 (64-bit)
1. Extract the entire ZIP into a writable folder, e.g. Documents\UniMatch.
   Use a local folder, preferably an ASCII-only path, not inside the ZIP.
2. You need Java 17+, not WSL, Maven, Gradle or a separately installed
   SQLite server. bin\engine.exe is included; a C++ compiler is needed only
   if it does not run on your PC or you change engine.cpp. The Java JAR is already compiled.
   Windows uses its built-in winsqlite3.dll.
3. Double-click START.bat. If the included engine does not work, delete
   bin\engine.exe, install g++ and run START.bat again: it automatically invokes BUILD.bat when bin\engine.exe is missing.
   Alternatively open a Visual Studio Developer Command Prompt and run
   BUILD.bat, then START.bat. The script supports g++ or Microsoft's cl.
4. If you only have portable tools, extract your approved JDK so java.exe
   is in tools\jdk\bin and MinGW-w64 so g++.exe is in tools\mingw64\bin.
   These distributions are NOT bundled. No admin privileges are normally
   necessary to extract approved tools, but university IT restrictions apply.
5. Keep the command window open. Visit http://127.0.0.1:18765
   (refresh if it opened before the server finished starting).
6. To stop the server press Ctrl+C. To run again, double-click START.bat.
   No need to recompile unless you change engine.cpp.

IMPORTANT: bin\engine.exe was cross-compiled on Linux with MinGW-w64 and has
NOT been run on Windows. Test it on the presentation PC in advance.
The included JAR and native Linux binary were built and tested on Linux.
Windows START/BUILD scripts and the winsqlite3 path are provided but untested.
Do not claim this will run on a university PC that blocks local executables,
Java, compilers or loopback web servers. Ask IT for permission if blocked.

LINUX x86-64
- Requires Java 17+ and system libsqlite3.so.0.
- Run: sh START.sh
- A compiled native engine is included. If incompatible, install/use a
  compatible g++ toolchain and run: sh BUILD.sh
- Open http://127.0.0.1:18765
- Other platforms and architectures are not verified.

PHONES AND DESKTOPS
The server reads the browser's User-Agent header. Phones get a bottom tab bar
and large buttons; computers and tablets get the sidebar. The detected device
is shown at the bottom of every page. web/app.js handles the two cases the
server cannot see: iPads that identify as Macs, and narrow desktop windows.
"Try it as a guest" gives each visitor a temporary student account.

HOSTING (any service that builds a Dockerfile)
Railway: New Project > Deploy from GitHub repo, then set two variables:
DEMO_PASSWORD (U1001 to U1012) and ADMIN_PASSWORD (ADMIN), 8+ characters
each. The public passwords below do NOT work when hosted.
Render: New > Blueprint reads render.yaml and asks for the same passwords.
Restarting or redeploying resets all data to the sample accounts.

LIVE UPDATES
Open pages ask the server every 3 seconds whether anything they show has
changed, and refresh themselves. A page someone is typing in is never
replaced; it shows a Refresh button instead.

UNIVERSITY SIGN-IN (SIMULATED)
Students sign in with a university ID or email. Their name and registered
classes are read from three tables that stand in for the university system:
uni_accounts, uni_courses and uni_enrollments. UniMatch creates a profile at
the first sign-in, and never lets students edit their name or classes. There
is no connection to any real university. Never enter a real password.

SAMPLE UNIVERSITY ACCOUNTS (local only; password demo1234)
ID      Name     Registered classes
U1001   Alya     CSIS330-01, CSIS320-01, MATH203-02  (100% match)
U1002   Omar     CSIS330-01, MATH203-02     (leads Software Project)
U1003   Sara     CSIS330-02, CSIS320-01     (other section)
U1004   Noor     CSIS405-01, MATH203-01     (other course, one empty class)
U1005   Layla    CSIS330-01, CSIS405-01     (never signed in)
U1006   Yousef   CSIS330-01, CSIS320-01     (member of Software Project)
U1007   Dana     CSIS330-01, MATH203-02     (waiting for Omar, 65%)
U1008   Khaled   CSIS330-01, CSIS405-01     (waiting for Omar, 15%)
U1009   Hessa, U1010 Reem, U1011 Faisal, U1012 Mariam  (lead other teams)
ADMIN   Administrator, password admin1234
Email sign-in works too, for example u1001@uni.example.

DEMONSTRATION
1. Sign in as U1005 (Layla). Her profile is created from her university
   record and her classes are already there. Add skills and save.
2. Sign in as U1002 (Omar), open My teams > Open workspace and leave it on
   the projector. Two applicants are ranked by match score.
3. The audience opens the site, taps "Try it as a guest" and requests to join
   Software Project. Each request appears in Omar's ranking within seconds.
4. Accept the best match. That person's phone says so, and My requests now
   links to the team workspace. The team holds 6 people; 2 places are taken.
5. Assign the new member a task. It reaches their phone; they can update it.
6. Sign in as U1003 (Sara): same course, other section, so she sees a
   different team. U1004 (Noor) has a class with no teams.
7. ADMIN can disable/enable students and archive/restore teams.

IMPLEMENTATION
src/UniMatch.java : Java HTTP server, password hashing, sessions, forms,
                   permission checks and application workflows.
src/engine.cpp    : C++17 matching algorithm AND SQLite database bridge.
                   Java starts one engine and sends it every score and
                   database request while the server runs.
src/schema.sql    : SQLite relational database schema.
web/style.css     : dashboard style matching the prior report.
web/app.js        : team search, live updates and layout corrections.
Dockerfile        : builds and runs the app on a web host.
render.yaml       : settings for hosting on Render.
UniMatch.jar      : compiled Java application (Java 17 class target).
bin/engine        : compiled Linux x86-64 native engine.
tests/test_app.py : repeatable isolated HTTP workflow test (Python 3).
tests/TEST_RESULTS.txt : actual run output.

The SQLite database is generated at data/unimatch.db on first startup.
No external drivers, web hosting or internet are needed once built.
To reset demo data, stop application and move/delete data/unimatch.db.
WARNING: that deletes all saved registration/team/task data.

To recompile Java after source changes (JDK 17+ required):
  mkdir classes
  javac --release 17 -d classes src/UniMatch.java
  jar cfe UniMatch.jar UniMatch -C classes .
Then start as usual. The JAR needs the src/schema.sql and web/ files,
so keep the project together.

LOCAL DEMO LIMITATIONS
- Demo passwords are public. Started normally, the server accepts only
  this computer (127.0.0.1). Hosted mode (UNIMATCH_PUBLIC=1) accepts anyone
  and uses private passwords. Never use actual student information.
- University accounts and class registration are simulated; integration with
  the real university systems is not built.
- Team leaders can review requests, assign tasks and update task
  statuses; no document upload or messaging. Requests can be cancelled,
  accepted or rejected, and sent again after cancellation or rejection; notifications cover request and task events and
  show upcoming/overdue assigned tasks. No email or push notifications.
- The administrator manages account and team active status; university
  identity verification, password reset, production security review,
  scalability and acceptance testing remain future work.
