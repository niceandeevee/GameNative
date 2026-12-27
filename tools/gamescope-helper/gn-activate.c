/*
 * ARM64 replacement for the gamescope payload's gn-activate.exe --watch, which is an x86 program and brought the
 * whole x86 emulator into memory. No C runtime, so little more than user32 is loaded.
 *
 * Joins the wine desktop "shell", then gives each program window the foreground once, as it appears. It ends when
 * the desktop is gone, or after a minute without a new window.
 */
#include <windows.h>

#define MAX_SEEN 128
#define POLL_MS 400
#define IDLE_MS 60000
#define SETTLE_MS 300
#define DESKTOP_WAIT_MS 180000

static const char desktop_name[] = "shell";
static HWND seen[MAX_SEEN];
static unsigned int seen_count;

struct scan
{
    HWND best;
    LONG area;
};

static BOOL is_desktop_window(HWND hwnd)
{
    static const char desktop_class[] = "#32769";
    char name[16] = "";
    unsigned int i;

    GetClassNameA(hwnd, name, sizeof(name));
    for (i = 0; i < sizeof(desktop_class); i++) if (name[i] != desktop_class[i]) return FALSE;
    return TRUE;
}

/* the largest visible window that hasn't had its turn */
static BOOL CALLBACK scan_window(HWND hwnd, LPARAM param)
{
    struct scan *scan = (struct scan *)param;
    DWORD pid = 0;
    unsigned int i;
    LONG width, height;
    RECT rect;

    if (!IsWindowVisible(hwnd) || !GetWindowRect(hwnd, &rect)) return TRUE;
    width = rect.right - rect.left;
    height = rect.bottom - rect.top;
    if (width <= 0 || height <= 0) return TRUE;
    GetWindowThreadProcessId(hwnd, &pid);
    if (pid == GetCurrentProcessId() || is_desktop_window(hwnd)) return TRUE;
    for (i = 0; i < seen_count; i++) if (seen[i] == hwnd) return TRUE;
    if (scan->best && width * height <= scan->area) return TRUE;
    scan->best = hwnd;
    scan->area = width * height;
    return TRUE;
}

static BOOL CALLBACK scan_children(HWND hwnd, LPARAM param)
{
    EnumChildWindows(hwnd, scan_window, param);
    return TRUE;
}

static void activate(HWND hwnd)
{
    DWORD self = GetCurrentThreadId(), target, current;

    if (GetForegroundWindow() == hwnd) return;
    SetForegroundWindow(hwnd);
    Sleep(SETTLE_MS);
    if (GetForegroundWindow() == hwnd) return;

    target = GetWindowThreadProcessId(hwnd, NULL);
    current = GetWindowThreadProcessId(GetForegroundWindow(), NULL);
    if (current == target) current = 0;
    if (target) AttachThreadInput(self, target, TRUE);
    if (current) AttachThreadInput(self, current, TRUE);
    SetForegroundWindow(hwnd);
    SetActiveWindow(hwnd);
    Sleep(SETTLE_MS);
    if (current) AttachThreadInput(self, current, FALSE);
    if (target) AttachThreadInput(self, target, FALSE);
}

static BOOL join_desktop(void)
{
    DWORD start = GetTickCount();
    HDESK desktop;

    while (!(desktop = OpenDesktopA(desktop_name, 0, FALSE, GENERIC_ALL)))
    {
        if (GetTickCount() - start >= DESKTOP_WAIT_MS) return FALSE;
        Sleep(200);
    }
    return SetThreadDesktop(desktop);
}

void __cdecl start(void)
{
    BOOL joined = join_desktop();
    DWORD last = GetTickCount();

    for (;;)
    {
        struct scan scan = { 0 };
        HDESK desktop;

        EnumWindows(scan_window, (LPARAM)&scan);
        EnumWindows(scan_children, (LPARAM)&scan);
        if (scan.best)
        {
            seen[seen_count % MAX_SEEN] = scan.best;
            if (seen_count < MAX_SEEN) seen_count++;
            activate(scan.best);
            last = GetTickCount();
        }
        else if (GetTickCount() - last >= IDLE_MS) break;

        if (joined)
        {
            if (!(desktop = OpenDesktopA(desktop_name, 0, FALSE, DESKTOP_READOBJECTS))) break;
            CloseDesktop(desktop);
        }
        Sleep(POLL_MS);
    }
    ExitProcess(0);
}
