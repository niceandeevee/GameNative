/*
 * winhandler - the Windows side of the app's WinHandler.java.
 *
 * Rewritten from the behaviour of Winlator's x86-64 winhandler.exe
 * (sha256 223da52e723670984a02247d2b32f2c2e325376c98e6dea40ef9eaca241438fc) so it can be
 * built for ARM64. No Winlator source was available or used.
 *
 *   winhandler.exe [/affinity <hex mask>] [/dir <directory>] [<program> [args...]]
 *
 * Starts <program> (default wfm.exe), then serves requests on UDP 127.0.0.1:7946 (app: 7947)
 * until no process with a higher id than its own has been seen three times in a row, 1 s apart.
 */
#define WIN32_LEAN_AND_MEAN
#define PSAPI_VERSION 2
#include <winsock2.h>
#include <windows.h>
#include <shellapi.h>
#include <tlhelp32.h>
#include <psapi.h>

#define CLIENT_PORT 7946   /* bound here */
#define SERVER_PORT 7947   /* the app */
#define PACKET_SIZE 64     /* every packet, both ways */

enum { REQ_EXIT = 0, REQ_INIT = 1, REQ_EXEC = 2, REQ_KILL_PROCESS = 3, REQ_LIST_PROCESSES = 4,
       REQ_GET_PROCESS = 5, REQ_SET_AFFINITY = 6, REQ_MOUSE_EVENT = 7, REQ_KEYBOARD_EVENT = 11,
       REQ_BRING_TO_FRONT = 12, REQ_CURSOR_POS = 13 };   /* 8, 9, 10 (gamepad) are not handled here */

/* msvcrt.dll, as the original */
typedef struct { int newmode; } startupinfo_t;
__declspec(dllimport) int __cdecl __getmainargs( int *, char ***, char ***, int, startupinfo_t * );
__declspec(dllimport) void __cdecl __set_app_type( int );
__declspec(dllimport) void *__cdecl malloc( size_t );
__declspec(dllimport) void *__cdecl realloc( void *, size_t );
__declspec(dllimport) void __cdecl free( void * );
int __cdecl strcmp( const char *, const char * );
__declspec(dllimport) int __cdecl _stricmp( const char *, const char * );
size_t __cdecl strlen( const char * );
__declspec(dllimport) long __cdecl strtol( const char *, char **, int );
__declspec(dllimport) void __cdecl exit( int );
void *__cdecl memcpy( void *, const void *, size_t );
void *__cdecl memset( void *, int, size_t );
WINUSERAPI void WINAPI SwitchToThisWindow( HWND, BOOL );

static SOCKET sock = INVALID_SOCKET;

static int get_int( const char *p ) { int v; memcpy( &v, p, sizeof(v) ); return v; }
static short get_short( const char *p ) { short v; memcpy( &v, p, sizeof(v) ); return v; }
static void put_int( char *p, int v ) { memcpy( p, &v, sizeof(v) ); }
static void put_short( char *p, short v ) { memcpy( p, &v, sizeof(v) ); }

/* copies a string of 'len' bytes at 'pos' of the packet; never reads past the packet */
static void get_string( const char *buf, int pos, int len, char *dst )
{
    if (len < 0 || pos < 0 || pos > PACKET_SIZE) len = 0;
    else if (len > PACKET_SIZE - pos) len = PACKET_SIZE - pos;
    memcpy( dst, buf + pos, len );
    dst[len] = 0;
}

static DWORD find_process( const char *name )
{
    PROCESSENTRY32 entry;
    DWORD pid = 0;
    HANDLE snap = CreateToolhelp32Snapshot( TH32CS_SNAPPROCESS, 0 );
    BOOL ret;

    entry.dwSize = sizeof(entry);
    for (ret = Process32First( snap, &entry ); ret; ret = Process32Next( snap, &entry ))
        if (!_stricmp( entry.szExeFile, name ))
        {
            pid = entry.th32ProcessID;
            break;
        }
    CloseHandle( snap );
    return pid;
}

/* case sensitive; stops the first match that can be opened */
static void kill_process( const char *name )
{
    PROCESSENTRY32 entry;
    HANDLE process, snap = CreateToolhelp32Snapshot( TH32CS_SNAPPROCESS, 0 );
    BOOL ret;

    entry.dwSize = sizeof(entry);
    for (ret = Process32First( snap, &entry ); ret; ret = Process32Next( snap, &entry ))
    {
        if (strcmp( entry.szExeFile, name )) continue;
        if (!(process = OpenProcess( PROCESS_TERMINATE, FALSE, entry.th32ProcessID ))) continue;
        TerminateProcess( process, 1 );
        CloseHandle( process );
        break;
    }
    CloseHandle( snap );
}

/* one GET_PROCESS reply per process that can be opened, all with the total count */
static void list_processes( const struct sockaddr_in *addr, int addr_len )
{
    /* packet: code, int 64, short count, short index, int pid, int64 working set, int affinity, byte wow64,
     * char name[32] (cut, maybe without a terminator) */
    char (*packets)[PACKET_SIZE] = NULL, (*grown)[PACKET_SIZE];
    PROCESSENTRY32 entry;
    int count = 0, i;
    HANDLE snap = CreateToolhelp32Snapshot( TH32CS_SNAPPROCESS, 0 );
    BOOL ret;

    entry.dwSize = sizeof(entry);
    for (ret = Process32First( snap, &entry ); ret; ret = Process32Next( snap, &entry ))
    {
        PROCESS_MEMORY_COUNTERS mem;
        DWORD_PTR affinity = 0, system = 0;
        ULONGLONG working_set;
        BOOL wow64 = FALSE;
        char *p;
        HANDLE process = OpenProcess( PROCESS_QUERY_INFORMATION | PROCESS_VM_READ, FALSE, entry.th32ProcessID );

        if (!process) continue;
        memset( &mem, 0, sizeof(mem) );
        GetProcessMemoryInfo( process, &mem, sizeof(mem) );
        GetProcessAffinityMask( process, &affinity, &system );
        IsWow64Process( process, &wow64 );
        CloseHandle( process );

        if (!(grown = realloc( packets, (count + 1) * sizeof(*packets) ))) break;
        packets = grown;
        p = packets[count++];
        memset( p, 0, PACKET_SIZE );
        working_set = mem.WorkingSetSize;
        p[0] = REQ_GET_PROCESS;
        put_int( p + 1, 64 );
        put_int( p + 9, entry.th32ProcessID );
        memcpy( p + 13, &working_set, sizeof(working_set) );
        put_int( p + 21, (int)affinity );
        p[25] = wow64 != 0;
        memcpy( p + 26, entry.szExeFile, 32 );
    }
    CloseHandle( snap );

    for (i = 0; i < count; i++)
    {
        put_short( packets[i] + 5, count );
        put_short( packets[i] + 7, i );
        if (sendto( sock, packets[i], PACKET_SIZE, 0, (const struct sockaddr *)addr, addr_len ) == SOCKET_ERROR) break;
    }
    free( packets );
}

static BOOL is_application_window( HWND hwnd )
{
    char title[256];

    return GetWindowTextA( hwnd, title, sizeof(title) ) && IsWindowVisible( hwnd ) && !GetParent( hwnd ) &&
           !GetWindow( hwnd, GW_OWNER ) && !(GetWindowLongW( hwnd, GWL_EXSTYLE ) & WS_EX_TOOLWINDOW);
}

static void bring_to_front( const char *name, LONGLONG handle )
{
    HWND hwnd = (HWND)(LONG_PTR)handle;
    DWORD pid, window_pid;

    if (handle <= 0)
    {
        if (!(pid = find_process( name ))) return;
        hwnd = NULL;
        do
        {
            if (!(hwnd = FindWindowExA( NULL, hwnd, NULL, NULL ))) return;
            window_pid = 0;
        } while (!GetWindowThreadProcessId( hwnd, &window_pid ) || window_pid != pid || !is_application_window( hwnd ));
    }
    ShowWindow( hwnd, SW_RESTORE );
    SwitchToThisWindow( hwnd, TRUE );
}

static void set_affinity( DWORD pid, DWORD_PTR mask )
{
    HANDLE process = OpenProcess( PROCESS_SET_INFORMATION | PROCESS_QUERY_INFORMATION, FALSE, pid );

    if (!process) return;
    SetProcessAffinityMask( process, mask );
    CloseHandle( process );
}

static void handle_request( const struct sockaddr_in *addr, int addr_len, char *buf )
{
    char str[PACKET_SIZE + 1], str2[PACKET_SIZE + 1];
    int len, len2;

    switch ((unsigned char)buf[0])
    {
    case REQ_EXIT:
        ExitProcess( 0 );

    case REQ_EXEC:  /* int size, int file length, int parameters length, file, parameters */
        len = get_int( buf + 5 );
        len2 = get_int( buf + 9 );
        get_string( buf, 13, len, str );
        get_string( buf, len < 0 || len > PACKET_SIZE ? PACKET_SIZE : 13 + len, len2, str2 );
        ShellExecuteA( NULL, "open", str, str2, NULL, SW_SHOWNORMAL );
        break;

    case REQ_KILL_PROCESS:  /* int length, name (int pid follows, unused as in the original) */
        get_string( buf, 5, get_int( buf + 1 ), str );
        kill_process( str );
        break;

    case REQ_LIST_PROCESSES:
        list_processes( addr, addr_len );
        break;

    case REQ_SET_AFFINITY:  /* int size, int pid, int mask, byte length, name */
    {
        DWORD pid = get_int( buf + 5 );

        len = (signed char)buf[13];
        if (!pid && len > 0)
        {
            get_string( buf, 14, len, str );
            pid = find_process( str );
        }
        set_affinity( pid, (DWORD)get_int( buf + 9 ) );
        break;
    }

    case REQ_MOUSE_EVENT:  /* int size, int flags, short dx, short dy, short wheel, byte feedback */
    {
        POINT pos;

        mouse_event( get_int( buf + 5 ), get_short( buf + 9 ), get_short( buf + 11 ), get_short( buf + 13 ), 0 );
        if (buf[15] != 1 || !GetCursorPos( &pos )) break;
        buf[0] = REQ_CURSOR_POS;
        put_short( buf + 1, (short)pos.x );
        put_short( buf + 3, (short)pos.y );
        sendto( sock, buf, PACKET_SIZE, 0, (const struct sockaddr *)addr, addr_len );
        break;
    }

    case REQ_KEYBOARD_EVENT:  /* byte vkey, int flags */
        keybd_event( buf[1], 0, get_int( buf + 2 ), 0 );
        break;

    case REQ_BRING_TO_FRONT:  /* int length, name, int64 window */
    {
        LONGLONG handle = 0;

        len = get_int( buf + 1 );
        get_string( buf, 5, len, str );
        if (len >= 0 && len <= PACKET_SIZE - 5 - (int)sizeof(handle)) memcpy( &handle, buf + 5 + len, sizeof(handle) );
        bring_to_front( str, handle );
        break;
    }
    }
}

static void close_socket(void)
{
    if (sock == INVALID_SOCKET) return;
    closesocket( sock );
    sock = INVALID_SOCKET;
}

static void run_server(void)
{
    struct sockaddr_in local, peer;
    int peer_len = sizeof(peer), reuse = 1;
    char buf[PACKET_SIZE];
    WSADATA data;

    if (WSAStartup( MAKEWORD( 2, 2 ), &data )) return;

    memset( &local, 0, sizeof(local) );
    local.sin_family = AF_INET;
    local.sin_port = htons( CLIENT_PORT );
    local.sin_addr.s_addr = inet_addr( "127.0.0.1" );
    peer = local;
    peer.sin_port = htons( SERVER_PORT );

    close_socket();
    if ((sock = socket( AF_INET, SOCK_DGRAM, IPPROTO_UDP )) != INVALID_SOCKET &&
        setsockopt( sock, SOL_SOCKET, SO_REUSEADDR, (const char *)&reuse, sizeof(reuse) ) != SOCKET_ERROR &&
        bind( sock, (const struct sockaddr *)&local, sizeof(local) ) != SOCKET_ERROR)
    {
        memset( buf, 0, sizeof(buf) );
        buf[0] = REQ_INIT;
        while (sendto( sock, buf, PACKET_SIZE, 0, (const struct sockaddr *)&peer, peer_len ) == SOCKET_ERROR) Sleep( 1 );

        while (recvfrom( sock, buf, PACKET_SIZE, 0, (struct sockaddr *)&peer, &peer_len ) != SOCKET_ERROR)
            handle_request( &peer, peer_len, buf );
    }
    close_socket();
    WSACleanup();
}

static DWORD WINAPI server_thread( void *arg )
{
    for (;;)  /* a receive error (such as the app not listening yet) starts over, with a new INIT */
    {
        run_server();
        Sleep( 100 );
    }
}

/* returns once no process with a higher id than ours was seen in three passes in a row */
static void wait_for_children( int affinity )
{
    PROCESSENTRY32 entry;
    DWORD own_pid = GetCurrentProcessId(), *done = NULL, *grown;
    int done_count = 0, empty = 0, i;

    for (;;)
    {
        HANDLE snap = CreateToolhelp32Snapshot( TH32CS_SNAPPROCESS, 0 );
        BOOL ret;

        entry.dwSize = sizeof(entry);
        ret = Process32First( snap, &entry );
        if (!ret) empty = 0;
        for (; ret; ret = Process32Next( snap, &entry ))
        {
            if (entry.th32ProcessID <= own_pid) continue;
            empty = 0;
            if (affinity <= 0) break;
            for (i = 0; i < done_count; i++) if (done[i] == entry.th32ProcessID) break;
            if (i < done_count) continue;
            if (!(grown = realloc( done, (done_count + 1) * sizeof(*done) ))) continue;
            done = grown;
            done[done_count++] = entry.th32ProcessID;
            set_affinity( entry.th32ProcessID, affinity );
        }
        CloseHandle( snap );
        if (empty > 1) break;
        empty++;
        Sleep( 1000 );
    }
    free( done );
}

/* joined with single spaces, quotes are not put back (the callers rely on that for "cmd /c ...") */
static char *join_args( char **argv, int start, int argc )
{
    size_t len = 0;
    char *ret, *p;
    int i;

    if (start >= argc) return NULL;
    for (i = start; i < argc; i++) len += strlen( argv[i] ) + 1;
    if (!(ret = p = malloc( len ))) return NULL;
    for (i = start; i < argc; i++)
    {
        len = strlen( argv[i] );
        if (i > start) *p++ = ' ';
        memcpy( p, argv[i], len );
        p += len;
    }
    *p = 0;
    return ret;
}

static int run( int argc, char **argv )
{
    SHELLEXECUTEINFOA info;
    const char *file = "wfm.exe", *dir = NULL;
    char *params = NULL;
    int i, affinity = 0;

    for (i = 1; i < argc; i += 2)
    {
        if (!strcmp( argv[i], "/affinity" ))
        {
            if (i + 1 < argc) affinity = strtol( argv[i + 1], NULL, 16 );
        }
        else if (!strcmp( argv[i], "/dir" ))
        {
            if (i + 1 < argc) dir = argv[i + 1];
        }
        else
        {
            file = argv[i];
            params = join_args( argv, i + 1, argc );
            break;
        }
    }

    CreateThread( NULL, 0, server_thread, NULL, 0, NULL );

    memset( &info, 0, sizeof(info) );
    info.cbSize = sizeof(info);
    info.fMask = SEE_MASK_NOCLOSEPROCESS;
    info.lpFile = file;
    info.lpParameters = params;
    info.lpDirectory = dir;
    info.nShow = SW_SHOW;
    ShellExecuteExA( &info );

    wait_for_children( affinity );
    return 0;
}

void WinMainCRTStartup(void)
{
    startupinfo_t startup = { 0 };
    char **argv, **envp;
    int argc;

    __set_app_type( 2 /* _GUI_APP */ );
    __getmainargs( &argc, &argv, &envp, 0, &startup );
    exit( run( argc, argv ) );
}
