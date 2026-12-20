/*
 * SmartX Shell v0.1 - taskbar + Start menu for Wine (plain Win32, no extra deps).
 * Build: x86_64-w64-mingw32-gcc -O2 -mwindows -municode? (not needed, ANSI build)
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <shellapi.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define BAR_H        48
#define START_W      120
#define BTN_W        170
#define BTN_GAP      4
#define CLOCK_W      110
#define MENU_W       340
#define ITEM_H       48
#define MAX_ITEMS    200
#define MAX_TASKS    24
#define MAX_VISIBLE  12
#define TIMER_ID     1

#define COL_BAR      RGB(11, 31, 58)
#define COL_BAR_TOP  RGB(24, 54, 92)
#define COL_ACCENT   RGB(34, 211, 238)
#define COL_TEXT     RGB(255, 255, 255)
#define COL_SEL      RGB(30, 80, 130)

typedef struct { char name[96]; char path[MAX_PATH]; int builtin; } MenuItem;
typedef struct { HWND hwnd; char title[80]; } Task;

static HINSTANCE g_inst;
static HWND g_bar, g_menu;
static HFONT g_font, g_fontBold;
static MenuItem g_items[MAX_ITEMS];
static int g_itemCount, g_scroll, g_hover = -1;
static Task g_tasks[MAX_TASKS];
static int g_taskCount;
static DWORD g_menuHiddenAt;
static int g_screenW, g_screenH;

/* ---------- Start menu content ---------- */
static void add_item(const char *name, const char *path, int builtin) {
    if (g_itemCount >= MAX_ITEMS) return;
    MenuItem *it = &g_items[g_itemCount++];
    strncpy(it->name, name, sizeof(it->name) - 1);
    it->name[sizeof(it->name) - 1] = 0;
    strncpy(it->path, path, sizeof(it->path) - 1);
    it->path[sizeof(it->path) - 1] = 0;
    it->builtin = builtin;
}

static int has_item(const char *name) {
    for (int i = 0; i < g_itemCount; i++)
        if (_stricmp(g_items[i].name, name) == 0) return 1;
    return 0;
}

static void scan_dir(const char *dir, int depth) {
    char pattern[MAX_PATH];
    WIN32_FIND_DATAA fd;
    snprintf(pattern, sizeof(pattern), "%s\\*", dir);
    HANDLE h = FindFirstFileA(pattern, &fd);
    if (h == INVALID_HANDLE_VALUE) return;
    do {
        if (fd.cFileName[0] == '.') continue;
        char full[MAX_PATH];
        snprintf(full, sizeof(full), "%s\\%s", dir, fd.cFileName);
        if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
            if (depth < 2) scan_dir(full, depth + 1);
        } else {
            size_t n = strlen(fd.cFileName);
            if (n > 4 && _stricmp(fd.cFileName + n - 4, ".lnk") == 0) {
                char name[96];
                strncpy(name, fd.cFileName, sizeof(name) - 1);
                name[sizeof(name) - 1] = 0;
                name[strlen(name) - 4] = 0;
                if (!has_item(name)) add_item(name, full, 0);
            }
        }
    } while (FindNextFileA(h, &fd));
    FindClose(h);
}

static int cmp_items(const void *a, const void *b) {
    const MenuItem *x = a, *y = b;
    if (x->builtin != y->builtin) return y->builtin - x->builtin; /* built-ins first */
    return _stricmp(x->name, y->name);
}

static void build_menu_items(void) {
    char base[MAX_PATH];
    g_itemCount = 0;
    add_item("File Manager", "explorer.exe", 1);
    add_item("Command Prompt", "cmd.exe", 1);
    add_item("Task Manager", "taskmgr.exe", 1);
    add_item("Registry Editor", "regedit.exe", 1);
    add_item("Control Panel", "control.exe", 1);

    if (GetEnvironmentVariableA("ProgramData", base, sizeof(base))) {
        char p[MAX_PATH];
        snprintf(p, sizeof(p), "%s\\Microsoft\\Windows\\Start Menu\\Programs", base);
        scan_dir(p, 0);
    }
    if (GetEnvironmentVariableA("APPDATA", base, sizeof(base))) {
        char p[MAX_PATH];
        snprintf(p, sizeof(p), "%s\\Microsoft\\Windows\\Start Menu\\Programs", base);
        scan_dir(p, 0);
    }
    qsort(g_items, g_itemCount, sizeof(MenuItem), cmp_items);
}

/* ---------- Task list ---------- */
static BOOL CALLBACK enum_cb(HWND h, LPARAM lp) {
    (void)lp;
    if (h == g_bar || h == g_menu) return TRUE;
    if (!IsWindowVisible(h) || GetWindow(h, GW_OWNER)) return TRUE;
    if (GetWindowLongA(h, GWL_EXSTYLE) & WS_EX_TOOLWINDOW) return TRUE;
    char title[80];
    if (!GetWindowTextA(h, title, sizeof(title))) return TRUE;
    if (g_taskCount < MAX_TASKS) {
        g_tasks[g_taskCount].hwnd = h;
        strcpy(g_tasks[g_taskCount].title, title);
        g_taskCount++;
    }
    return TRUE;
}

static void refresh_tasks(void) {
    Task old[MAX_TASKS];
    int oldCount = g_taskCount;
    memcpy(old, g_tasks, sizeof(old));
    g_taskCount = 0;
    EnumWindows(enum_cb, 0);
    if (oldCount != g_taskCount || memcmp(old, g_tasks, sizeof(Task) * g_taskCount) != 0)
        InvalidateRect(g_bar, NULL, FALSE);
}

/* ---------- Drawing helpers ---------- */
static void fill(HDC dc, RECT *r, COLORREF c) {
    HBRUSH b = CreateSolidBrush(c);
    FillRect(dc, r, b);
    DeleteObject(b);
}

static void draw_text(HDC dc, const char *s, RECT *r, UINT fmt) {
    SetBkMode(dc, TRANSPARENT);
    SetTextColor(dc, COL_TEXT);
    DrawTextA(dc, s, -1, r, fmt | DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
}

static void draw_x_logo(HDC dc, int x, int y, int sz) {
    HPEN white = CreatePen(PS_SOLID, sz / 4, RGB(255, 255, 255));
    HPEN cyan = CreatePen(PS_SOLID, sz / 4, COL_ACCENT);
    HGDIOBJ old = SelectObject(dc, white);
    MoveToEx(dc, x + sz, y, NULL); LineTo(dc, x, y + sz);
    SelectObject(dc, cyan);
    MoveToEx(dc, x, y, NULL); LineTo(dc, x + sz, y + sz);
    SelectObject(dc, old);
    DeleteObject(white); DeleteObject(cyan);
}

/* ---------- Start menu window ---------- */
static int visible_count(void) { return g_itemCount < MAX_VISIBLE ? g_itemCount : MAX_VISIBLE; }
static int menu_height(void) { return visible_count() * ITEM_H + 8; }

static void hide_menu(void) {
    if (g_menu && IsWindowVisible(g_menu)) {
        ShowWindow(g_menu, SW_HIDE);
        g_menuHiddenAt = GetTickCount();
    }
}

static void toggle_menu(void) {
    if (IsWindowVisible(g_menu)) { hide_menu(); return; }
    if (GetTickCount() - g_menuHiddenAt < 300) return; /* click that just closed it */
    build_menu_items();
    g_scroll = 0; g_hover = -1;
    int h = menu_height();
    SetWindowPos(g_menu, HWND_TOPMOST, 0, g_screenH - BAR_H - h, MENU_W, h, SWP_SHOWWINDOW);
    SetForegroundWindow(g_menu);
    InvalidateRect(g_menu, NULL, TRUE);
}

static LRESULT CALLBACK menu_proc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_PAINT: {
        PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps);
        RECT rc; GetClientRect(h, &rc);
        fill(dc, &rc, COL_BAR);
        SelectObject(dc, g_font);
        for (int i = 0; i < visible_count(); i++) {
            int idx = i + g_scroll;
            if (idx >= g_itemCount) break;
            RECT r = { 4, 4 + i * ITEM_H, MENU_W - 4, 4 + (i + 1) * ITEM_H };
            if (idx == g_hover) fill(dc, &r, COL_SEL);
            RECT t = { r.left + 16, r.top, r.right - 8, r.bottom };
            draw_text(dc, g_items[idx].name, &t, DT_LEFT);
        }
        HPEN pen = CreatePen(PS_SOLID, 1, COL_ACCENT);
        HGDIOBJ old = SelectObject(dc, pen);
        MoveToEx(dc, 0, 0, NULL); LineTo(dc, MENU_W - 1, 0);
        SelectObject(dc, old); DeleteObject(pen);
        EndPaint(h, &ps);
        return 0;
    }
    case WM_MOUSEMOVE: {
        int idx = (HIWORD(l) - 4) / ITEM_H + g_scroll;
        if (idx != g_hover) { g_hover = idx; InvalidateRect(h, NULL, FALSE); }
        return 0;
    }
    case WM_MOUSEWHEEL: {
        int d = (short)HIWORD(w) > 0 ? -1 : 1;
        int max = g_itemCount - MAX_VISIBLE; if (max < 0) max = 0;
        g_scroll += d; if (g_scroll < 0) g_scroll = 0; if (g_scroll > max) g_scroll = max;
        InvalidateRect(h, NULL, FALSE);
        return 0;
    }
    case WM_LBUTTONUP: {
        int idx = (HIWORD(l) - 4) / ITEM_H + g_scroll;
        if (idx >= 0 && idx < g_itemCount) {
            char path[MAX_PATH]; strcpy(path, g_items[idx].path);
            hide_menu();
            ShellExecuteA(NULL, "open", path, NULL, NULL, SW_SHOWNORMAL);
        }
        return 0;
    }
    case WM_ACTIVATE:
        if (LOWORD(w) == WA_INACTIVE) hide_menu();
        return 0;
    case WM_MOUSEACTIVATE:
        return MA_ACTIVATE;
    }
    return DefWindowProcA(h, m, w, l);
}

/* ---------- Taskbar window ---------- */
static RECT task_rect(int i) {
    RECT r = { START_W + 8 + i * (BTN_W + BTN_GAP), 4,
               START_W + 8 + i * (BTN_W + BTN_GAP) + BTN_W, BAR_H - 4 };
    return r;
}

static LRESULT CALLBACK bar_proc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_CREATE:
        SetTimer(h, TIMER_ID, 1000, NULL);
        return 0;
    case WM_TIMER:
        refresh_tasks();
        { RECT c = { g_screenW - CLOCK_W, 0, g_screenW, BAR_H }; InvalidateRect(h, &c, FALSE); }
        return 0;
    case WM_PAINT: {
        PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps);
        RECT rc; GetClientRect(h, &rc);
        fill(dc, &rc, COL_BAR);
        RECT top = { 0, 0, rc.right, 2 }; fill(dc, &top, COL_ACCENT);
        SelectObject(dc, g_fontBold);

        RECT sb = { 4, 4, START_W, BAR_H - 4 };
        fill(dc, &sb, COL_BAR_TOP);
        draw_x_logo(dc, 16, 14, 18);
        RECT st = { 44, 4, START_W, BAR_H - 4 };
        draw_text(dc, "Start", &st, DT_LEFT);

        SelectObject(dc, g_font);
        HWND fg = GetForegroundWindow();
        for (int i = 0; i < g_taskCount; i++) {
            RECT r = task_rect(i);
            if (r.right > g_screenW - CLOCK_W) break;
            fill(dc, &r, g_tasks[i].hwnd == fg ? COL_SEL : COL_BAR_TOP);
            if (g_tasks[i].hwnd == fg) {
                RECT u = { r.left, r.bottom - 3, r.right, r.bottom }; fill(dc, &u, COL_ACCENT);
            }
            RECT t = { r.left + 10, r.top, r.right - 8, r.bottom };
            draw_text(dc, g_tasks[i].title, &t, DT_LEFT);
        }

        SYSTEMTIME s; GetLocalTime(&s);
        char tm[32]; int hr = s.wHour % 12; if (!hr) hr = 12;
        snprintf(tm, sizeof(tm), "%d:%02d %s", hr, s.wMinute, s.wHour >= 12 ? "PM" : "AM");
        RECT ct = { g_screenW - CLOCK_W, 0, g_screenW - 8, BAR_H };
        draw_text(dc, tm, &ct, DT_RIGHT);
        EndPaint(h, &ps);
        return 0;
    }
    case WM_LBUTTONUP: {
        int x = LOWORD(l), y = HIWORD(l);
        if (x < START_W) { toggle_menu(); return 0; }
        POINT p = { x, y };
        for (int i = 0; i < g_taskCount; i++) {
            RECT r = task_rect(i);
            if (PtInRect(&r, p)) {
                HWND t = g_tasks[i].hwnd;
                if (IsIconic(t)) { ShowWindow(t, SW_RESTORE); SetForegroundWindow(t); }
                else if (GetForegroundWindow() == t) ShowWindow(t, SW_MINIMIZE);
                else SetForegroundWindow(t);
                InvalidateRect(h, NULL, FALSE);
                return 0;
            }
        }
        return 0;
    }
    case WM_MOUSEACTIVATE:
        return MA_NOACTIVATE;
    case WM_DESTROY:
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcA(h, m, w, l);
}

static void reserve_work_area(void) {
    RECT wa = { 0, 0, g_screenW, g_screenH - BAR_H };
    SystemParametersInfoA(SPI_SETWORKAREA, 0, &wa, SPIF_UPDATEINIFILE | SPIF_SENDCHANGE);
}

int WINAPI WinMain(HINSTANCE inst, HINSTANCE prev, LPSTR cmd, int show) {
    (void)prev; (void)cmd; (void)show;
    g_inst = inst;

    /* single instance */
    HANDLE mtx = CreateMutexA(NULL, TRUE, "SmartXShellSingleton");
    if (GetLastError() == ERROR_ALREADY_EXISTS) return 0;

    g_screenW = GetSystemMetrics(SM_CXSCREEN);
    g_screenH = GetSystemMetrics(SM_CYSCREEN);

    g_font = CreateFontA(-20, 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, "Tahoma");
    g_fontBold = CreateFontA(-20, 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, "Tahoma");

    WNDCLASSA wc = {0};
    wc.hInstance = inst; wc.hCursor = LoadCursorA(NULL, IDC_ARROW);
    wc.lpfnWndProc = bar_proc;  wc.lpszClassName = "SmartXTaskbar";
    RegisterClassA(&wc);
    wc.lpfnWndProc = menu_proc; wc.lpszClassName = "SmartXStartMenu";
    RegisterClassA(&wc);

    g_bar = CreateWindowExA(WS_EX_TOOLWINDOW | WS_EX_TOPMOST, "SmartXTaskbar", "SmartX Taskbar",
            WS_POPUP | WS_VISIBLE, 0, g_screenH - BAR_H, g_screenW, BAR_H, NULL, NULL, inst, NULL);
    g_menu = CreateWindowExA(WS_EX_TOOLWINDOW | WS_EX_TOPMOST, "SmartXStartMenu", "SmartX Start",
            WS_POPUP, 0, 0, MENU_W, 100, NULL, NULL, inst, NULL);

    reserve_work_area();
    refresh_tasks();

    MSG msg;
    while (GetMessageA(&msg, NULL, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageA(&msg);
    }
    CloseHandle(mtx);
    return 0;
}
