/* Managed textures keep their contents when DXVK frees their system memory copies.
 * i686-w64-mingw32-clang -O2 -Wno-everything texture-copies.c -ld3d9 -luser32; run beside DXVK's d3d9.dll with
 * WINEDLLOVERRIDES=d3d9=n, argument: number of 1.3 MB textures. It stops for 0.7 s at every "AT" line, to measure. */
#define COBJMACROS
#define INITGUID
#include <windows.h>
#include <d3d9.h>
#include <stdio.h>
#include <stdlib.h>
static IDirect3DDevice9 *dev; static int bad, checks;
#define F4(a,b,c,d) MAKEFOURCC(a,b,c,d)
struct fmt { D3DFORMAT f; int bw, bytes; const char *n; } fm[] = {
 {D3DFMT_DXT1,4,8,"DXT1"},{D3DFMT_DXT5,4,16,"DXT5"},{D3DFMT_A8R8G8B8,1,4,"ARGB8"},{D3DFMT_X8R8G8B8,1,4,"XRGB8"},{D3DFMT_DXT3,4,16,"DXT3"},
 {D3DFMT_L8,1,1,"L8"},{D3DFMT_A8L8,1,2,"A8L8"},{D3DFMT_R5G6B5,1,2,"R5G6B5"},{D3DFMT_A8,1,1,"A8"},{D3DFMT_V8U8,1,2,"V8U8"},
 {D3DFMT_A16B16G16R16F,1,8,"RGBA16F"},{D3DFMT_G16R16F,1,4,"RG16F"},{D3DFMT_R32F,1,4,"R32F"},{D3DFMT_A2B10G10R10,1,4,"A2BGR10"},{D3DFMT_A4R4G4B4,1,2,"ARGB4"},{D3DFMT_A1R5G5B5,1,2,"A1RGB5"},{D3DFMT_L6V5U5,1,2,"L6V5U5"},{D3DFMT_X8L8V8U8,1,4,"X8L8V8U8"}};
#define NF (sizeof(fm)/sizeof(*fm))
struct tex { IDirect3DBaseTexture9 *t; int kind,f,w,h,d,lv; unsigned seed; };
static unsigned rnd(unsigned x){ x^=x<<13; x^=x>>17; x^=x<<5; return x; }
static HRESULT lk(struct tex *t,int face,int l,D3DLOCKED_BOX *b,DWORD fl){ HRESULT h; D3DLOCKED_RECT r;
 if(t->kind==2) return IDirect3DVolumeTexture9_LockBox((IDirect3DVolumeTexture9*)t->t,l,b,NULL,fl);
 if(t->kind==1) h=IDirect3DCubeTexture9_LockRect((IDirect3DCubeTexture9*)t->t,face,l,&r,NULL,fl); else h=IDirect3DTexture9_LockRect((IDirect3DTexture9*)t->t,l,&r,NULL,fl);
 b->RowPitch=r.Pitch; b->SlicePitch=0; b->pBits=r.pBits; return h; }
static void ul(struct tex *t,int face,int l){ if(t->kind==2) IDirect3DVolumeTexture9_UnlockBox((IDirect3DVolumeTexture9*)t->t,l); else if(t->kind==1) IDirect3DCubeTexture9_UnlockRect((IDirect3DCubeTexture9*)t->t,face,l); else IDirect3DTexture9_UnlockRect((IDirect3DTexture9*)t->t,l); }
static int m1(int a){ return a>0?a:1; }
/* write or check every level; floats kept finite so that a copy can't change them */
static int all(struct tex *t,int write,DWORD fl){ int errs=0; for(int face=0; face<(t->kind==1?6:1); face++) for(int l=0;l<t->lv;l++){ D3DLOCKED_BOX b; struct fmt *f=&fm[t->f];
  if(FAILED(lk(t,face,l,&b,fl)) || !b.pBits){ printf("lock failed %s %dx%d l%d\n",f->n,t->w,t->h,l); return 1; }
  int bw=(m1(t->w>>l)+f->bw-1)/f->bw, bh=(m1(t->h>>l)+f->bw-1)/f->bw, bd=m1(t->d>>l); unsigned s=t->seed+face*977+l*31+1; s*=2654435761u; if(!s)s=1;
  for(int z=0;z<bd;z++) for(int y=0;y<bh;y++){ unsigned char *p=(unsigned char*)b.pBits+z*b.SlicePitch+y*b.RowPitch; for(int x=0;x<bw*f->bytes;x++){ s=rnd(s); unsigned char v=s>>11; if(f->f==D3DFMT_A16B16G16R16F||f->f==D3DFMT_G16R16F||f->f==D3DFMT_R32F){ if(x&1) v&=0x3f; }
    if(f->f==D3DFMT_V8U8 && v==0x80) v=0x81;
    if(write) p[x]=v; else if(p[x]!=v) errs++; } }
  ul(t,face,l); } return errs; }
static int mk(struct tex *t,int kind,int f,int w,int h,int d,int lv,unsigned seed){ HRESULT r; t->kind=kind;t->f=f;t->w=w;t->h=h;t->d=d;t->seed=seed;
 if(kind==2) r=IDirect3DDevice9_CreateVolumeTexture(dev,w,h,d,lv,0,fm[f].f,D3DPOOL_MANAGED,(IDirect3DVolumeTexture9**)&t->t,NULL);
 else if(kind==1) r=IDirect3DDevice9_CreateCubeTexture(dev,w,lv,0,fm[f].f,D3DPOOL_MANAGED,(IDirect3DCubeTexture9**)&t->t,NULL);
 else r=IDirect3DDevice9_CreateTexture(dev,w,h,lv,0,fm[f].f,D3DPOOL_MANAGED,(IDirect3DTexture9**)&t->t,NULL);
 if(FAILED(r)){ t->t=NULL; return 0; } t->lv=IDirect3DBaseTexture9_GetLevelCount(t->t); if(kind!=2)t->d=1; return 1; }
static void mem(const char *w){ printf("AT %s\n",w); fflush(stdout); Sleep(700); }
static void ok(const char *w,int errs){ checks++; if(errs) bad++; printf("%s %s (%d)\n",errs?"BAD ":"ok  ",w,errs); fflush(stdout); }
static IDirect3DSurface9 *rt,*sys;
static unsigned px(struct tex *t,int x,int y){ struct {float x,y,z,w,u,v;} q[4]={{0,0,0,1,0,0},{64,0,0,1,1,0},{0,64,0,1,0,1},{64,64,0,1,1,1}}; IDirect3DSurface9 *bb; D3DLOCKED_RECT r; unsigned c;
 for(int i=0;i<4;i++){q[i].x-=.5f;q[i].y-=.5f;} IDirect3DDevice9_GetRenderTarget(dev,0,&bb); IDirect3DDevice9_SetRenderTarget(dev,0,rt); IDirect3DDevice9_BeginScene(dev);
 IDirect3DDevice9_SetFVF(dev,D3DFVF_XYZRHW|D3DFVF_TEX1); IDirect3DDevice9_SetTexture(dev,0,t->t); IDirect3DDevice9_SetSamplerState(dev,0,D3DSAMP_MINFILTER,D3DTEXF_POINT); IDirect3DDevice9_SetSamplerState(dev,0,D3DSAMP_MAGFILTER,D3DTEXF_POINT);
 IDirect3DDevice9_SetTextureStageState(dev,0,D3DTSS_COLOROP,D3DTOP_SELECTARG1); IDirect3DDevice9_SetTextureStageState(dev,0,D3DTSS_COLORARG1,D3DTA_TEXTURE); IDirect3DDevice9_SetRenderState(dev,D3DRS_CULLMODE,D3DCULL_NONE); IDirect3DDevice9_SetRenderState(dev,D3DRS_ZENABLE,0);
 IDirect3DDevice9_DrawPrimitiveUP(dev,D3DPT_TRIANGLESTRIP,2,q,sizeof(q[0])); IDirect3DDevice9_EndScene(dev); IDirect3DDevice9_SetTexture(dev,0,NULL); IDirect3DDevice9_SetRenderTarget(dev,0,bb); IDirect3DSurface9_Release(bb);
 IDirect3DDevice9_GetRenderTargetData(dev,rt,sys); IDirect3DSurface9_LockRect(sys,&r,NULL,D3DLOCK_READONLY); c=*(unsigned*)((char*)r.pBits+y*r.Pitch+x*4)&0xffffff; IDirect3DSurface9_UnlockRect(sys); return c; }
static void fill(struct tex *t,RECT *rc,unsigned c,DWORD fl){ D3DLOCKED_RECT r; IDirect3DTexture9_LockRect((IDirect3DTexture9*)t->t,0,&r,rc,fl); int w=rc?rc->right-rc->left:t->w,h=rc?rc->bottom-rc->top:t->h; for(int y=0;y<h;y++)for(int x=0;x<w;x++)((unsigned*)((char*)r.pBits+y*r.Pitch))[x]=c; IDirect3DTexture9_UnlockRect((IDirect3DTexture9*)t->t,0); }
static struct tex big[600], sm[NF*8];
int main(int argc,char **argv){ int nbig=argc>1?atoi(argv[1]):100; HWND w=CreateWindowA("static","t",WS_VISIBLE|WS_POPUP,0,0,64,64,0,0,0,0); D3DPRESENT_PARAMETERS pp={0}; IDirect3D9 *d=Direct3DCreate9(D3D_SDK_VERSION);
 pp.Windowed=1;pp.SwapEffect=D3DSWAPEFFECT_DISCARD;pp.BackBufferWidth=pp.BackBufferHeight=64;pp.BackBufferFormat=D3DFMT_X8R8G8B8;pp.PresentationInterval=D3DPRESENT_INTERVAL_IMMEDIATE;
 if(!d||FAILED(IDirect3D9_CreateDevice(d,0,D3DDEVTYPE_HAL,w,D3DCREATE_HARDWARE_VERTEXPROCESSING,&pp,&dev))){puts("no device");return 2;}
 IDirect3DDevice9_CreateRenderTarget(dev,64,64,D3DFMT_X8R8G8B8,0,0,0,&rt,NULL); IDirect3DDevice9_CreateOffscreenPlainSurface(dev,64,64,D3DFMT_X8R8G8B8,D3DPOOL_SYSTEMMEM,&sys,NULL);
 mem("start"); int n=0,e; DWORD t0;
 for(unsigned f=0;f<NF;f++){ int sz[][5]={{0,256,128,1,0},{0,64,64,1,0},{0,300,200,1,1},{0,100,52,1,0},{1,64,64,1,0},{2,32,16,8,0}}; for(int k=0;k<6;k++) if(mk(&sm[n],sz[k][0],f,sz[k][1],sz[k][2],sz[k][3],sz[k][4],1000+n)){ all(&sm[n],1,0); IDirect3DBaseTexture9_PreLoad(sm[n].t); n++; } else printf("     no %s kind %d\n",fm[f].n,sz[k][0]); }
 struct tex a,b,c,g; mk(&a,0,2,64,64,1,1,0); mk(&b,0,2,64,64,1,1,0); mk(&c,0,2,64,64,1,1,0); mk(&g,0,2,64,64,1,1,0);
 fill(&a,NULL,0xff112233,0); fill(&b,NULL,0xff445566,0); fill(&c,NULL,0xff778899,0); fill(&g,NULL,0xffaabbcc,0); ok("draw a",px(&a,5,5)!=0x112233); ok("draw b",px(&b,5,5)!=0x445566); ok("draw c",px(&c,5,5)!=0x778899); ok("draw g",px(&g,5,5)!=0xaabbcc);
 RECT rc={16,16,32,32}; fill(&g,&rc,0xff010203,D3DLOCK_NO_DIRTY_UPDATE); /* must survive until it is marked dirty */
 t0=GetTickCount(); for(int i=0;i<nbig;i++){ if(!mk(&big[i],0,1,1024,1024,1,0,50000+i)){puts("big failed");break;} all(&big[i],1,0); IDirect3DBaseTexture9_PreLoad(big[i].t); } printf("load ms %lu\n",GetTickCount()-t0); mem("loaded");
 ok("draw a after drop",px(&a,5,5)!=0x112233);
 fill(&a,&rc,0xff0a0b0c,0); ok("edit a: inside",px(&a,20,20)!=0x0a0b0c); ok("edit a: outside",px(&a,5,5)!=0x112233);
 IDirect3DTexture9_AddDirtyRect((IDirect3DTexture9*)b.t,NULL); ok("dirty b, not locked",px(&b,5,5)!=0x445566); fill(&b,&rc,0xff0d0e0f,0); ok("edit b: inside",px(&b,20,20)!=0x0d0e0f); ok("edit b: outside",px(&b,5,5)!=0x445566);
 IDirect3DTexture9_AddDirtyRect((IDirect3DTexture9*)g.t,&rc); ok("g: edit marked dirty later",px(&g,20,20)!=0x010203); ok("g: outside",px(&g,5,5)!=0xaabbcc);
 t0=GetTickCount(); for(int i=0;i<760;i++) IDirect3DDevice9_Present(dev,NULL,NULL,NULL,NULL); printf("760 frames ms %lu\n",GetTickCount()-t0); mem("idle");
 int seen[NF]={0}; t0=GetTickCount(); for(int i=0;i<n;i++){ e=all(&sm[i],0,D3DLOCK_READONLY); if(e){ char s[80]; sprintf(s,"%s kind %d %dx%d",fm[sm[i].f].n,sm[i].kind,sm[i].w,sm[i].h); ok(s,e);} else {checks++; seen[sm[i].f]++;} } for(unsigned f=0;f<NF;f++) printf("     %s: %d same\n",fm[f].n,seen[f]); printf("%d read back, ms %lu\n",n,GetTickCount()-t0);
 e=0; for(int i=0;i<nbig&&big[i].t;i+=7) e+=all(&big[i],0,D3DLOCK_READONLY); ok("big ones",e);
 for(int i=0;i<nbig&&big[i].t;i++) if(i%5) { IDirect3DBaseTexture9_Release(big[i].t); big[i].t=NULL; } mem("4 of 5 released");
 e=0; for(int i=0;i<nbig;i+=5) if(big[i].t) e+=all(&big[i],0,0); ok("rest",e);
 for(int i=0;i<nbig;i++) if(big[i].t) IDirect3DBaseTexture9_Release(big[i].t); mem("released");
 printf("RESULT %d checks, %d bad\n",checks,bad); return bad!=0; }
