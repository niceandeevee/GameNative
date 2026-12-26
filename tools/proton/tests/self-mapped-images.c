#include <windows.h>
#include <winternl.h>
#include <initguid.h>
#include <mmdeviceapi.h>
#include <dxgi1_2.h>
#include <d3d11.h>
#include <stdio.h>
static FILE *f;
#define P(...) do{fprintf(f,__VA_ARGS__);fflush(f);}while(0)
static LONG WINAPI veh(EXCEPTION_POINTERS*e){DWORD c=e->ExceptionRecord->ExceptionCode; if(c==0x40010006||c==0x4001000A||c==0x406D1388)return 0;
 P("  CRASH %08lx at %p (info %llx)\n",c,e->ExceptionRecord->ExceptionAddress,(unsigned long long)(e->ExceptionRecord->NumberParameters>1?e->ExceptionRecord->ExceptionInformation[1]:0)); TerminateProcess(GetCurrentProcess(),9); return 0;}
static void hex(const char*n,void*p){P("  %s %p:",n,p); for(int i=0;i<16;i++)P(" %02x",((BYTE*)p)[i]); P("\n");}
static void*expo(BYTE*b,const char*n){IMAGE_NT_HEADERS*nt=(void*)(b+((IMAGE_DOS_HEADER*)b)->e_lfanew);IMAGE_EXPORT_DIRECTORY*x=(void*)(b+nt->OptionalHeader.DataDirectory[0].VirtualAddress);
 DWORD*nm=(void*)(b+x->AddressOfNames),*fn=(void*)(b+x->AddressOfFunctions);WORD*o=(void*)(b+x->AddressOfNameOrdinals);
 for(DWORD i=0;i<x->NumberOfNames;i++)if(!strcmp((char*)b+nm[i],n))return b+fn[o[i]];return 0;}
static void imports(BYTE*b){IMAGE_NT_HEADERS*nt=(void*)(b+((IMAGE_DOS_HEADER*)b)->e_lfanew);DWORD r=nt->OptionalHeader.DataDirectory[1].VirtualAddress;if(!r)return;
 for(IMAGE_IMPORT_DESCRIPTOR*d=(void*)(b+r);d->Name;d++){HMODULE m=LoadLibraryA((char*)b+d->Name);ULONG64*t=(void*)(b+d->FirstThunk),*o=(void*)(b+(d->OriginalFirstThunk?d->OriginalFirstThunk:d->FirstThunk));DWORD old;
  for(;*o;o++,t++){VirtualProtect(t,8,PAGE_READWRITE,&old);*t=(ULONG64)GetProcAddress(m,(*o>>63)?(char*)(*o&0xffff):(char*)b+(DWORD)*o+2);}}}
static void relocs(BYTE*b){IMAGE_NT_HEADERS*nt=(void*)(b+((IMAGE_DOS_HEADER*)b)->e_lfanew);LONG64 d=(LONG64)b-nt->OptionalHeader.ImageBase;IMAGE_DATA_DIRECTORY*r=&nt->OptionalHeader.DataDirectory[5];
 for(BYTE*p=b+r->VirtualAddress,*e=p+r->Size;p<e;){IMAGE_BASE_RELOCATION*h=(void*)p;if(!h->SizeOfBlock)break;WORD*w=(void*)(h+1);for(DWORD i=0;i<(h->SizeOfBlock-8)/2;i++)if((w[i]>>12)==10)*(LONG64*)(b+h->VirtualAddress+(w[i]&0xfff))+=d;p+=h->SizeOfBlock;}}
static HANDLE open_(const char*n){DWORD acc=GENERIC_READ|GENERIC_EXECUTE;char p[300];sprintf(p,"C:\\windows\\system32\\%s",n);HANDLE h=CreateFileA(p,acc,1,0,3,0,0);if(h==INVALID_HANDLE_VALUE)P("  open failed %lu\n",GetLastError());return h;}
typedef DWORD (WINAPI*F0)(void);typedef int(WINAPI*LEN)(LPCWSTR);
static void img(const char*dll,const char*fn,int fix){ // section image mapping
 HANDLE h=open_(dll),s=CreateFileMappingA(h,0,fix==2?PAGE_READONLY|SEC_IMAGE:PAGE_EXECUTE_READ|SEC_IMAGE,0,0,0);BYTE*b=MapViewOfFile(s,fix==2?FILE_MAP_READ:FILE_MAP_READ|FILE_MAP_EXECUTE,0,0,0);if(b){IMAGE_NT_HEADERS*nt=(void*)(b+((IMAGE_DOS_HEADER*)b)->e_lfanew);P("  machine %x magic %x\n",nt->FileHeader.Machine,nt->OptionalHeader.Magic);}
 P("  section %p view %p err %lu\n",s,b,GetLastError());if(!b)return;if(fix)imports(b);void*p=expo(b,fn);hex(fn,p);P("  called -> %lu\n",((F0)p)());}
static void raw(const char*dll,const char*fn){HANDLE h=open_(dll),s=CreateFileMappingA(h,0,PAGE_READONLY,0,0,0);BYTE*v=MapViewOfFile(s,FILE_MAP_READ,0,0,0);
 IMAGE_NT_HEADERS*nt=(void*)(v+((IMAGE_DOS_HEADER*)v)->e_lfanew);P("  machine %x\n",nt->FileHeader.Machine);BYTE*b=VirtualAlloc(0,nt->OptionalHeader.SizeOfImage,MEM_COMMIT|MEM_RESERVE,PAGE_EXECUTE_READWRITE);
 memcpy(b,v,nt->OptionalHeader.SizeOfHeaders);IMAGE_SECTION_HEADER*c=IMAGE_FIRST_SECTION(nt);for(int i=0;i<nt->FileHeader.NumberOfSections;i++)memcpy(b+c[i].VirtualAddress,v+c[i].PointerToRawData,min(c[i].SizeOfRawData,c[i].Misc.VirtualSize));
 relocs(b);imports(b);void*p=expo(b,fn);hex(fn,p);P("  called -> %lu\n",((F0)p)());}
static BYTE*near_(void*a){for(LONG64 o=0x10000;o<0x7000000;o+=0x10000){BYTE*r=VirtualAlloc((void*)(((LONG64)a&~0xffff)+o),4096,MEM_COMMIT|MEM_RESERVE,PAGE_EXECUTE_READWRITE);if(r)return r;}return 0;}
static volatile LONG hits;static void hit(void){InterlockedIncrement(&hits);}
// 14 byte absolute jump to a stub that counts; the original is not run again
static ULONG64 stubfn(void){hit();return 1234;}
static void patch(void*t){DWORD old;BYTE j[14]={0xff,0x25,0,0,0,0};*(void**)(j+6)=stubfn;VirtualProtect(t,14,PAGE_EXECUTE_READWRITE,&old);memcpy(t,j,14);VirtualProtect(t,14,old,&old);FlushInstructionCache(GetCurrentProcess(),t,14);}
static void hook(const char*dll,const char*fn,int follow){HMODULE m=LoadLibraryA(dll);BYTE*p=(void*)GetProcAddress(m,fn);hex(fn,p);
 if(follow){for(int i=0;i<16;i++)if(p[i]==0xe9){p=p+i+5+*(int*)(p+i+1);break;}hex("follow",p);}
 patch(p);P("  x64 call -> %llu hits %ld\n",((ULONG64(WINAPI*)(void*,void*,void*,void*))GetProcAddress(m,fn))(0,0,0,0),hits);}
static ULONG WINAPI (*orig)(void*);
static void vt(void*obj,int i,const char*n){void*p=(*(void***)obj)[i];hex(n,p);patch(p);P("  call -> %lu hits %ld\n",((ULONG(WINAPI*)(void*))p)(obj),hits);}
static void sysc(void){HMODULE n=GetModuleHandleA("ntdll");BYTE*p=(void*)GetProcAddress(n,"NtClose");hex("NtClose",p);int id=-1;for(int i=0;i<24;i++)if(p[i]==0xb8){id=*(int*)(p+i+1);break;}P("  syscall number %d\n",id);if(id<0)return;
 BYTE c[]={0x4c,0x8b,0xd1,0xb8,0,0,0,0,0x0f,0x05,0xc3};*(int*)(c+4)=id;BYTE*x=VirtualAlloc(0,4096,MEM_COMMIT,PAGE_EXECUTE_READWRITE);memcpy(x,c,sizeof c);P("  direct syscall -> %08lx (want c0000008)\n",((NTSTATUS(NTAPI*)(HANDLE))x)((HANDLE)0x7777));}
static void sysq(void){NTSTATUS(NTAPI*q)(int,void*,ULONG,ULONG*)=(void*)GetProcAddress(GetModuleHandleA("ntdll"),"NtQuerySystemInformation");ULONG l=0;ULONG ci[2]={8,0};P("  codeintegrity -> %08lx opts %lx\n",q(0x67,ci,8,&l),ci[1]);BYTE kd[2]={9,9};P("  kerneldebugger -> %08lx %d %d\n",q(0x23,kd,2,&l),kd[0],kd[1]);
 ULONG64 port=5;P("  debugport -> %08lx %llx\n",NtQueryInformationProcess(GetCurrentProcess(),7,&port,8,0),port);}
static void cmp(void){const char*d[]={"ntdll.dll","kernel32.dll","kernelbase.dll","gdi32.dll","user32.dll","win32u.dll"};for(int k=0;k<6;k++){HMODULE m=LoadLibraryA(d[k]);HANDLE h=open_(d[k]),s=CreateFileMappingA(h,0,PAGE_READONLY|SEC_IMAGE,0,0,0);BYTE*b=MapViewOfFile(s,FILE_MAP_READ,0,0,0);IMAGE_NT_HEADERS*nt=(void*)(b+((IMAGE_DOS_HEADER*)b)->e_lfanew);IMAGE_SECTION_HEADER*c=IMAGE_FIRST_SECTION(nt);
  for(int i=0;i<nt->FileHeader.NumberOfSections;i++)if(c[i].Characteristics&0x20000000){DWORD diff=0,first=0;for(DWORD j=0;j<c[i].Misc.VirtualSize;j++)if(((BYTE*)m)[c[i].VirtualAddress+j]!=b[c[i].VirtualAddress+j]){if(!diff)first=j;diff++;}P("  %s %.8s size %lx: %lu bytes differ from the file (first %lx)\n",d[k],c[i].Name,c[i].Misc.VirtualSize,diff,first);}}}
int main(int c,char**v){int k=c>1?atoi(v[1]):0;if(!k){DeleteFileA("C:\\out.txt");int ts[]={1,2,14,15,5,6,7,8,10,13};for(int q=0;q<10;q++){int i=ts[q];char l[300];sprintf(l,"C:\\t.exe %d",i);STARTUPINFOA si={sizeof si};PROCESS_INFORMATION pi;CreateProcessA(0,l,0,0,0,0,0,0,&si,&pi);DWORD r=WaitForSingleObject(pi.hProcess,40000),x=0;GetExitCodeProcess(pi.hProcess,&x);f=fopen("C:\\out.txt","a");P("  == exit %lx%s\n",x,r?" TIMEOUT":"");fclose(f);if(r)TerminateProcess(pi.hProcess,1);}return 0;}
 f=fopen("C:\\out.txt","a");AddVectoredExceptionHandler(1,veh);CoInitialize(0);
 switch(k){
 case 1:P("1 map gdi32 as image, call GdiGetBatchLimit\n");img("gdi32.dll","GdiGetBatchLimit",1);break;
 case 2:P("2 map kernelbase as image, call GetCurrentProcessId, no fixups\n");img("kernelbase.dll","GetCurrentProcessId",0);break;
 case 3:P("3 copy gdi32 by hand into private memory and call it\n");raw("gdi32.dll","GdiGetBatchLimit");break;
 case 4:P("4 copy kernelbase by hand, call GetCurrentProcessId\n");raw("kernelbase.dll","GetCurrentProcessId");break;
 case 5:P("5 direct system call\n");sysc();break;
 case 6:P("6 debugger/code integrity questions\n");sysq();break;
 case 7:P("7 loaded DLL code against its file\n");cmp();break;
 case 8:P("8 hook user32 GetForegroundWindow at its start\n");hook("user32.dll","GetForegroundWindow",0);break;
 case 9:P("9 hook user32 GetForegroundWindow, following its jump\n");hook("user32.dll","GetForegroundWindow",1);break;
 case 10:P("10 hook d3d11 D3D11CreateDevice at its start\n");hook("d3d11.dll","D3D11CreateDevice",0);break;
 case 11:{P("11 hook a DXGI factory method (Release)\n");IDXGIFactory1*x=0;HRESULT(WINAPI*cf)(REFIID,void**)=(void*)GetProcAddress(LoadLibraryA("dxgi.dll"),"CreateDXGIFactory1");HRESULT r=cf(&IID_IDXGIFactory1,(void**)&x);P("  factory %08lx %p\n",r,x);if(x)vt(x,2,"Release");break;}
 case 12:{P("12 hook an audio method (IMMDeviceEnumerator AddRef)\n");IMMDeviceEnumerator*x=0;HRESULT r=CoCreateInstance(&CLSID_MMDeviceEnumerator,0,1,&IID_IMMDeviceEnumerator,(void**)&x);P("  enumerator %08lx %p\n",r,x);if(x)vt(x,1,"AddRef");break;}
 case 14:P("14 map gdi32 read only as image, call GdiGetBatchLimit\n");img("gdi32.dll","GdiGetBatchLimit",2);break;
 case 15:P("15 map gdi32 as image, call CreateSolidBrush (into win32u)\n");img("gdi32.dll","CreateSolidBrush",1);break;
 case 13:{P("13 return address check and stack walk from gdi32 callback\n");void*bt[16];int n=RtlCaptureStackBackTrace(0,16,bt,0);P("  frames %d\n",n);break;}
 }P("  done\n");return 0;}
