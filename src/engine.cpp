#include <iostream>
#include <string>
#include <set>
#include <vector>
#include <sstream>
#include <algorithm>
#include <cctype>
#include <stdexcept>
#ifdef _WIN32
#include <windows.h>
#else
#include <dlfcn.h>
#endif
using namespace std;
struct sqlite3;
#ifdef _WIN32
auto lib=LoadLibraryW(L"winsqlite3.dll");
void* symbol(const char* n){return reinterpret_cast<void*>(GetProcAddress(lib,n));}
#else
auto lib=dlopen("libsqlite3.so.0",RTLD_NOW);
void* symbol(const char* n){return dlsym(lib,n);}
#endif
template<class T>T load(const char* n){auto p=symbol(n);if(!p)throw runtime_error(string("SQLite function unavailable: ")+n);return reinterpret_cast<T>(p);}
string trim(string s){auto a=s.find_first_not_of(" \t\r\n");if(a==string::npos)return "";s=s.substr(a,s.find_last_not_of(" \t\r\n")-a+1);for(char &c:s)c=tolower((unsigned char)c);return s;}
set<string> tokens(string s){set<string> t;istringstream in(s);string x;while(getline(in,x,',')){x=trim(x);if(!x.empty())t.insert(x);}return t;}
double overlap(string a,string b){auto x=tokens(a),y=tokens(b);int n=0;for(auto &v:y)n+=x.count(v);return y.empty()?1.0:double(n)/y.size();}
int row(void*,int n,char** vals,char**){const char* h="0123456789abcdef";for(int i=0;i<n;i++){if(i)cout<<'\t';if(vals[i])for(auto p=(unsigned char*)vals[i];*p;p++)cout<<h[*p>>4]<<h[*p&15];}cout<<'\n';return 0;}
string unhex(string s){string out;for(size_t i=0;i+1<s.size();i+=2)out+=char(stoul(s.substr(i,2),nullptr,16));return out;}
string scoreFields(const vector<string>&v){
 if(trim(v[0])!=trim(v[6])||trim(v[1])!=trim(v[7]))return "-1";
 double a=40*overlap(v[2],v[8]),b=30*overlap(v[3],v[9]),c=20*(trim(v[4])==trim(v[10])),d=10*(trim(v[5])==trim(v[11]));
 ostringstream out;out<<a<<" "<<b<<" "<<c<<" "<<d;return out.str();
}
// Java starts one engine and keeps it running. Each request is one line:
//   sql <hex-encoded SQL>        -> one line of tab-separated hex values per row, then OK
//   score <12 hex values>        -> the score line, then OK
// Values are separated by single spaces (an empty value is allowed). Failures answer: ERR <message>
int main(int argc,char**argv){try{
 if(argc!=3||string(argv[1])!="serve")throw runtime_error("Usage: engine serve <database>");
 if(!lib)throw runtime_error("SQLite library unavailable");
 auto open=load<int(*)(const char*,sqlite3**)>("sqlite3_open");auto close=load<int(*)(sqlite3*)>("sqlite3_close");auto exec=load<int(*)(sqlite3*,const char*,int(*)(void*,int,char**,char**),void*,char**)>("sqlite3_exec");auto err=load<const char*(*)(sqlite3*)>("sqlite3_errmsg");sqlite3* db=nullptr;
 if(open(argv[2],&db)!=0){if(db)close(db);throw runtime_error("Cannot open database");}
 exec(db,"PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;",nullptr,nullptr,nullptr);
 string line;
 while(getline(cin,line)){
  if(!line.empty()&&line.back()=='\r')line.pop_back();
  vector<string> part;size_t from=0,at;while((at=line.find(' ',from))!=string::npos){part.push_back(line.substr(from,at-from));from=at+1;}part.push_back(line.substr(from));
  if(part[0]=="sql"&&part.size()==2){
   if(exec(db,unhex(part[1]).c_str(),row,nullptr,nullptr)!=0){string message=err(db);exec(db,"ROLLBACK;",nullptr,nullptr,nullptr);cout<<"ERR "<<message<<endl;continue;}
  }else if(part[0]=="score"&&part.size()==13){
   vector<string> v;for(int i=1;i<13;i++)v.push_back(unhex(part[i]));cout<<scoreFields(v)<<'\n';
  }else{cout<<"ERR Unknown request"<<endl;continue;}
  cout<<"OK"<<endl;
 }
 close(db);return 0;
 }catch(const exception&e){cout<<"ERR "<<e.what()<<endl;return 1;}}
