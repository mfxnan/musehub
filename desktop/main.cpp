// MuseHub desktop — C++ Win32 + WebView2, tanpa framework.
// Sidebar daftar akun, sesi terpisah per akun (userDataFolder sendiri),
// proxy per akun (--proxy-server), deteksi nama akun, tema gelap/terang.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <shlobj.h>
#include <shellapi.h>
#include <objbase.h>
#include <string>
#include <vector>
#include <map>
#include <memory>
#include <algorithm>
#include "WebView2.h"
#include "loader_dll.h"

#ifdef __MINGW32__
__CRT_UUID_DECL(ICoreWebView2EnvironmentOptions,0x2fde08a8,0x1e9a,0x4766,0x8c,0x05,0x95,0xa9,0xce,0xb9,0xd1,0xc5)
__CRT_UUID_DECL(ICoreWebView2ExecuteScriptCompletedHandler,0x49511172,0xcc67,0x4bca,0x99,0x23,0x13,0x71,0x12,0xf4,0xc4,0xcc)
__CRT_UUID_DECL(ICoreWebView2NavigationCompletedEventHandler,0xd33a35bf,0x1c49,0x4f98,0x93,0xab,0x00,0x6e,0x05,0x33,0xfe,0x1c)
__CRT_UUID_DECL(ICoreWebView2CreateCoreWebView2ControllerCompletedHandler,0x6c4819f3,0xc9b7,0x4260,0x81,0x27,0xc9,0xf5,0xbd,0xe7,0xf6,0x8c)
__CRT_UUID_DECL(ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler,0x4e8a3389,0xc9d8,0x4bd2,0xb6,0xb5,0x12,0x4f,0xee,0x6c,0xc1,0x4d)
__CRT_UUID_DECL(ICoreWebView2_3,0xa0d6df20,0x3b92,0x416d,0xaa,0x0c,0x43,0x7a,0x9c,0x72,0x78,0x57)
__CRT_UUID_DECL(ICoreWebView2TrySuspendCompletedHandler,0x00f206a7,0x9d17,0x4605,0x91,0xf6,0x4e,0x8e,0x4d,0xe1,0x92,0xe3)
#endif


static std::wstring W(const std::string& s) {
    if (s.empty()) return L"";
    int n = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), (int)s.size(), nullptr, 0);
    std::wstring r(n, 0);
    MultiByteToWideChar(CP_UTF8, 0, s.c_str(), (int)s.size(), &r[0], n);
    return r;
}
static std::string U(const std::wstring& s) {
    if (s.empty()) return "";
    int n = WideCharToMultiByte(CP_UTF8, 0, s.c_str(), (int)s.size(), nullptr, 0, nullptr, nullptr);
    std::string r(n, 0);
    WideCharToMultiByte(CP_UTF8, 0, s.c_str(), (int)s.size(), &r[0], n, nullptr, nullptr);
    return r;
}
static std::string jsonEsc(const std::string& s) {
    std::string r;
    for (char c : s) {
        if (c == '"' || c == '\\') { r += '\\'; r += c; }
        else if ((unsigned char)c < 0x20) { char b[8]; wsprintfA(b, "\\u%04x", c); r += b; }
        else r += c;
    }
    return r;
}
// Ambil nilai string "key":"..." dari potongan JSON sederhana.
static std::string jsonGet(const std::string& j, const std::string& key, size_t from = 0) {
    std::string pat = "\"" + key + "\"";
    size_t p = j.find(pat, from);
    if (p == std::string::npos) return "";
    p = j.find(':', p + pat.size());
    if (p == std::string::npos) return "";
    p = j.find('"', p);
    if (p == std::string::npos) return "";
    std::string r;
    for (size_t i = p + 1; i < j.size(); i++) {
        if (j[i] == '\\' && i + 1 < j.size()) {
            char c = j[++i];
            if (c == 'n') r += '\n'; else if (c == 't') r += '\t';
            else if (c == 'u' && i + 4 < j.size()) {
                unsigned code = (unsigned)strtoul(j.substr(i + 1, 4).c_str(), nullptr, 16);
                i += 4;
                wchar_t wc = (wchar_t)code;
                r += U(std::wstring(1, wc));
            } else r += c;
        } else if (j[i] == '"') break;
        else r += j[i];
    }
    return r;
}

struct Account {
    std::string id;       // folder profil
    std::string name;     // nama manual (menang atas deteksi)
    std::string detected; // nama terdeteksi otomatis
    std::string proxy;    // http:// / socks5:// / ip:port:user:pass
    std::string display() const {
        if (!name.empty()) return name;
        if (!detected.empty()) return detected;
        return "Akun";
    }
};

struct Session {
    ICoreWebView2Environment* env = nullptr;
    ICoreWebView2Controller* ctrl = nullptr;
    ICoreWebView2* web = nullptr;
    bool creating = false;
    bool suspended = false;
    DWORD lastUsed = 0;
};
// Batas sesi hidup bersamaan: akun aktif + 1 sebelumnya (suspended).
// Akun lain ditutup total (proses Chromium-nya mati, RAM bebas);
// login tetap tersimpan di folder profil, dibuka lagi = muat ulang.
static const int MAX_LIVE_SESSIONS = 2;

static HWND g_hwnd = nullptr;
static HINSTANCE g_inst = nullptr;
static std::vector<Account> g_accounts;
static int g_current = -1;
static bool g_dark = true;
static bool g_sidebar = true;
static std::map<std::string, Session> g_sessions;
static std::vector<HWND> g_acctBtns;
static HWND g_title = nullptr, g_status = nullptr;
static HFONT g_font=nullptr,g_fontB=nullptr,g_fontS=nullptr,g_fontTitle=nullptr;
static const int SIDEBAR_W = 252, TOPBAR_H = 54;
static const wchar_t* HOME_URL = L"https://muse.ai/";

static std::wstring dataDir() {
    wchar_t path[MAX_PATH];
    if (SUCCEEDED(SHGetFolderPathW(nullptr, CSIDL_LOCAL_APPDATA, nullptr, 0, path))) {
        std::wstring d = std::wstring(path) + L"\\MuseHub";
        CreateDirectoryW(d.c_str(), nullptr);
        return d;
    }
    return L".";
}
static void saveAccounts() {
    std::string j = "{\"dark\":" + std::string(g_dark ? "true" : "false") + ",\"accounts\":[";
    for (size_t i = 0; i < g_accounts.size(); i++) {
        auto& a = g_accounts[i];
        if (i) j += ",";
        j += "{\"id\":\"" + jsonEsc(a.id) + "\",\"name\":\"" + jsonEsc(a.name) +
             "\",\"detected\":\"" + jsonEsc(a.detected) + "\",\"proxy\":\"" + jsonEsc(a.proxy) + "\"}";
    }
    j += "]}";
    std::wstring f = dataDir() + L"\\accounts.json";
    HANDLE h = CreateFileW(f.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, 0, nullptr);
    if (h != INVALID_HANDLE_VALUE) {
        DWORD wr; WriteFile(h, j.data(), (DWORD)j.size(), &wr, nullptr); CloseHandle(h);
    }
}
static void loadAccounts() {
    std::wstring f = dataDir() + L"\\accounts.json";
    HANDLE h = CreateFileW(f.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, 0, nullptr);
    if (h == INVALID_HANDLE_VALUE) return;
    DWORD sz = GetFileSize(h, nullptr);
    std::string j(sz, 0); DWORD rd = 0;
    ReadFile(h, &j[0], sz, &rd, nullptr); CloseHandle(h);
    g_dark = j.find("\"dark\":false") == std::string::npos;
    size_t pos = 0;
    while (true) {
        size_t p = j.find("\"id\"", pos);
        if (p == std::string::npos) break;
        Account a;
        a.id = jsonGet(j, "id", p);
        a.name = jsonGet(j, "name", p);
        a.detected = jsonGet(j, "detected", p);
        a.proxy = jsonGet(j, "proxy", p);
        if (!a.id.empty()) g_accounts.push_back(a);
        pos = p + 4;
    }
}
static std::string newId() {
    char b[32];
    wsprintfA(b, "a%lu%lu", (unsigned long)GetTickCount(), (unsigned long)(rand() % 100000));
    return b;
}
// Normalisasi proxy ke argumen Chromium --proxy-server.
// Format didukung: scheme://host:port, host:port (http), host:port:user:pass (http+auth).
static std::wstring proxyArg(const std::string& p) {
    if (p.empty()) return L"";
    std::string v = p;
    if (v.find("://") == std::string::npos) {
        // host:port:user:pass ?
        std::vector<std::string> parts; size_t s = 0;
        while (true) { size_t c = v.find(':', s); if (c == std::string::npos) { parts.push_back(v.substr(s)); break; } parts.push_back(v.substr(s, c - s)); s = c + 1; }
        if (parts.size() == 4) v = "http://" + parts[2] + ":" + parts[3] + "@" + parts[0] + ":" + parts[1];
        else v = "http://" + v;
    }
    return L"--proxy-server=\"" + W(v) + L"\"";
}

template <typename T>
struct CallbackBase : T {
    LONG ref = 1;
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        if (riid == __uuidof(IUnknown) || riid == __uuidof(T)) { *ppv = this; AddRef(); return S_OK; }
        *ppv = nullptr; return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&ref); }
    ULONG STDMETHODCALLTYPE Release() override {
        LONG r = InterlockedDecrement(&ref);
        if (r == 0) delete this;
        return r;
    }
};

// EnvironmentOptions minimal (tanpa WRL/ATL).
struct EnvOptions : ICoreWebView2EnvironmentOptions {
    LONG ref = 1;
    std::wstring args, lang, version = L"131.0.2903.40";
    BOOL sso = FALSE;
    static HRESULT copyStr(const std::wstring& s, LPWSTR* out) {
        if (!out) return E_POINTER;
        *out = (LPWSTR)CoTaskMemAlloc((s.size() + 1) * sizeof(wchar_t));
        if (!*out) return E_OUTOFMEMORY;
        memcpy(*out, s.c_str(), (s.size() + 1) * sizeof(wchar_t));
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        if (riid == __uuidof(IUnknown) || riid == __uuidof(ICoreWebView2EnvironmentOptions)) {
            *ppv = this; AddRef(); return S_OK;
        }
        *ppv = nullptr; return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&ref); }
    ULONG STDMETHODCALLTYPE Release() override {
        LONG r = InterlockedDecrement(&ref); if (!r) delete this; return r;
    }
    HRESULT STDMETHODCALLTYPE get_AdditionalBrowserArguments(LPWSTR* v) override { return copyStr(args, v); }
    HRESULT STDMETHODCALLTYPE put_AdditionalBrowserArguments(LPCWSTR v) override { args = v ? v : L""; return S_OK; }
    HRESULT STDMETHODCALLTYPE get_Language(LPWSTR* v) override { return copyStr(lang, v); }
    HRESULT STDMETHODCALLTYPE put_Language(LPCWSTR v) override { lang = v ? v : L""; return S_OK; }
    HRESULT STDMETHODCALLTYPE get_TargetCompatibleBrowserVersion(LPWSTR* v) override { return copyStr(version, v); }
    HRESULT STDMETHODCALLTYPE put_TargetCompatibleBrowserVersion(LPCWSTR v) override { version = v ? v : L""; return S_OK; }
    HRESULT STDMETHODCALLTYPE get_AllowSingleSignOnUsingOSPrimaryAccount(BOOL* v) override { *v = sso; return S_OK; }
    HRESULT STDMETHODCALLTYPE put_AllowSingleSignOnUsingOSPrimaryAccount(BOOL v) override { sso = v; return S_OK; }
};

static void layout();
static void rebuildSidebar();
static void switchAccount(int idx);
static void detectIdentity(const std::string& id);
static void setStatus(const std::wstring& s) { if (g_status) SetWindowTextW(g_status, s.c_str()); }

struct ScriptDone : CallbackBase<ICoreWebView2ExecuteScriptCompletedHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(HRESULT hr, LPCWSTR result) override {
        if (SUCCEEDED(hr) && result) {
            std::string r = U(result);
            std::string name = jsonGet(r, "name");
            if (!name.empty() && name != "Akun") {
                for (auto& a : g_accounts) if (a.id == id && a.detected != name) {
                    a.detected = name; saveAccounts(); rebuildSidebar();
                }
            }
        }
        return S_OK;
    }
};
static void detectIdentity(const std::string& id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end() || !it->second.web) return;
    static const wchar_t* script = LR"JS(
(function(){try{
 var bad=/^(home|search|settings|profile|account|menu|new chat|chats|projects|artifacts)$/i;
 function clean(t){t=(t||'').replace(/\s+/g,' ').trim();return t;}
 var els=document.querySelectorAll('button,a,[role=button]');
 for(var i=0;i<els.length;i++){var e=els[i];
  var img=e.querySelector('img');
  var hint=((e.getAttribute('aria-label')||'')+' '+(e.className||'')+' '+((img&&(img.alt+' '+img.src))||'')).toLowerCase();
  if(img&&(hint.indexOf('avatar')>=0||hint.indexOf('profile')>=0||hint.indexOf('fbcdn')>=0||hint.indexOf('scontent')>=0)){
   var t=clean(e.innerText||e.textContent);
   if(t&&t.length<60&&!bad.test(t))return JSON.stringify({name:t.split('\n')[0]});
   var al=clean(e.getAttribute('aria-label'));
   if(al&&!bad.test(al))return JSON.stringify({name:al.replace(/^profile[:\s]*/i,'')});
  }}
 var m=document.body.innerText.match(/[\w.+-]+@[\w-]+\.[\w.]+/);
 if(m)return JSON.stringify({name:m[0]});
 return JSON.stringify({name:''});
}catch(e){return JSON.stringify({name:''});}})()
)JS";
    auto* cb = new ScriptDone(); cb->id = id;
    it->second.web->ExecuteScript(script, cb);
    cb->Release();
}

struct NavDone : CallbackBase<ICoreWebView2NavigationCompletedEventHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(ICoreWebView2*, ICoreWebView2NavigationCompletedEventArgs*) override {
        detectIdentity(id);
        return S_OK;
    }
};
struct CtrlDone : CallbackBase<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(HRESULT hr, ICoreWebView2Controller* ctrl) override {
        Session& s = g_sessions[id];
        s.creating = false;
        if (FAILED(hr) || !ctrl) { setStatus(L"WebView2 gagal dibuat. Pastikan runtime WebView2 terpasang."); return S_OK; }
        s.ctrl = ctrl; ctrl->AddRef();
        s.lastUsed = GetTickCount();
        ctrl->get_CoreWebView2(&s.web);
        {   // matikan fitur yang tidak perlu (hemat proses/CPU kecil)
            ICoreWebView2Settings* set = nullptr;
            if (s.web && SUCCEEDED(s.web->get_Settings(&set)) && set) {
                set->put_IsStatusBarEnabled(FALSE);
                set->put_AreDevToolsEnabled(FALSE);
                set->put_IsBuiltInErrorPageEnabled(TRUE);
                set->Release();
            }
        }
        if (s.web) {
            auto* nav = new NavDone(); nav->id = id;
            EventRegistrationToken tok;
            s.web->add_NavigationCompleted(nav, &tok);
            nav->Release();
            s.web->Navigate(HOME_URL);
        }
        layout();
        return S_OK;
    }
};
struct EnvDone : CallbackBase<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(HRESULT hr, ICoreWebView2Environment* env) override {
        Session& s = g_sessions[id];
        if (FAILED(hr) || !env) { s.creating = false; setStatus(L"Environment WebView2 gagal (proxy/runtime?)."); return S_OK; }
        s.env = env; env->AddRef();
        auto* cb = new CtrlDone(); cb->id = id;
        env->CreateCoreWebView2Controller(g_hwnd, cb);
        cb->Release();
        return S_OK;
    }
};

typedef HRESULT (STDAPICALLTYPE *CreateEnvFn)(PCWSTR, PCWSTR, ICoreWebView2EnvironmentOptions*,
    ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler*);
static CreateEnvFn g_createEnv = nullptr;
static bool loadLoader() {
    if (g_createEnv) return true;
    wchar_t tmp[MAX_PATH]; GetTempPathW(MAX_PATH, tmp);
    std::wstring dir = std::wstring(tmp) + L"MuseHub";
    CreateDirectoryW(dir.c_str(), nullptr);
    std::wstring dll = dir + L"\\WebView2Loader.dll";
    HANDLE h = CreateFileW(dll.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, 0, nullptr);
    if (h != INVALID_HANDLE_VALUE) {
        DWORD wr; WriteFile(h, kLoaderDll, kLoaderDllLen, &wr, nullptr); CloseHandle(h);
    }
    HMODULE mod = LoadLibraryW(dll.c_str());
    if (!mod) return false;
    g_createEnv = (CreateEnvFn)GetProcAddress(mod, "CreateCoreWebView2EnvironmentWithOptions");
    return g_createEnv != nullptr;
}

static void ensureSession(const Account& a) {
    Session& s = g_sessions[a.id];
    if (s.ctrl || s.creating) return;
    s.creating = true;
    std::wstring profile = dataDir() + L"\\profiles\\" + W(a.id);
    CreateDirectoryW((dataDir() + L"\\profiles").c_str(), nullptr);
    CreateDirectoryW(profile.c_str(), nullptr);
    auto* opts = new EnvOptions();
    // Flag hemat RAM/CPU yang aman untuk satu halaman SPA:
    // 1 renderer per environment, cache disk dibatasi 32MB,
    // fitur latar belakang yang tidak dipakai dimatikan.
    opts->args = L"--renderer-process-limit=1"
                 L" --disk-cache-size=33554432"
                 L" --media-cache-size=8388608"
                 L" --disable-features=Translate,MediaRouter,OptimizationHints,AutofillServerCommunication,InterestFeedContentSuggestions"
                 L" --disable-background-networking"
                 L" --disable-component-update"
                 L" --disable-domain-reliability"
                 L" --no-first-run";
    std::wstring px = proxyArg(a.proxy);
    if (!px.empty()) opts->args += L" " + px;
    auto* cb = new EnvDone(); cb->id = a.id;
    HRESULT hr = loadLoader() ? g_createEnv(nullptr, profile.c_str(), opts, cb) : E_FAIL;
    if (FAILED(hr)) { s.creating = false; setStatus(L"WebView2 runtime tidak ditemukan."); }
    opts->Release(); cb->Release();
}
static void closeSession(const std::string& id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end()) return;
    if (it->second.ctrl) it->second.ctrl->Close();
    if (it->second.web) it->second.web->Release();
    if (it->second.ctrl) it->second.ctrl->Release();
    if (it->second.env) it->second.env->Release();
    g_sessions.erase(it);
}

struct SuspendDone : CallbackBase<ICoreWebView2TrySuspendCompletedHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(HRESULT hr, BOOL success) override {
        auto it = g_sessions.find(id);
        if (it != g_sessions.end()) it->second.suspended = SUCCEEDED(hr) && success;
        return S_OK;
    }
};
// Bekukan renderer akun tidak aktif: JS/timer berhenti, memori
// dilepas Chromium. Syarat WebView2: controller harus tidak visible.
static void suspendSession(const std::string& id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end() || !it->second.web || it->second.suspended) return;
    ICoreWebView2_3* w3 = nullptr;
    if (SUCCEEDED(it->second.web->QueryInterface(__uuidof(ICoreWebView2_3), (void**)&w3)) && w3) {
        auto* cb = new SuspendDone(); cb->id = id;
        w3->TrySuspend(cb);
        cb->Release(); w3->Release();
    }
}
static void resumeSession(const std::string& id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end() || !it->second.web) return;
    ICoreWebView2_3* w3 = nullptr;
    if (SUCCEEDED(it->second.web->QueryInterface(__uuidof(ICoreWebView2_3), (void**)&w3)) && w3) {
        w3->Resume(); w3->Release();
    }
    it->second.suspended = false;
    it->second.lastUsed = GetTickCount();
}
// Tutup sesi terlama sampai jumlah hidup <= MAX_LIVE_SESSIONS.
static void enforceSessionCap(const std::string& keepId) {
    while ((int)g_sessions.size() > MAX_LIVE_SESSIONS) {
        std::string oldest; DWORD oldestT = MAXDWORD;
        for (auto& kv : g_sessions) {
            if (kv.first == keepId) continue;
            if (kv.second.lastUsed < oldestT) { oldestT = kv.second.lastUsed; oldest = kv.first; }
        }
        if (oldest.empty()) break;
        closeSession(oldest);
    }
}

// ---------- UI (owner-drawn, bahasa desain APK: sky-blue) ----------
enum { ID_ADD = 1001, ID_THEME, ID_HOME, ID_RELOAD, ID_BURGER, ID_PROXY, ID_RENAME, ID_DELETE, ID_ACCT = 2000 };
static HWND mkBtn(HWND parent, const wchar_t* text, int id, int x, int y, int w, int h) {
    HWND b=CreateWindowExW(0, L"BUTTON", text, WS_CHILD | WS_VISIBLE | BS_OWNERDRAW,
                           x, y, w, h, parent, (HMENU)(INT_PTR)id, g_inst, nullptr);
    if(g_font) SendMessageW(b,WM_SETFONT,(WPARAM)g_font,TRUE);
    return b;
}
struct Pal{ COLORREF bg,side,top1,top2,card,sel,selBorder,text,sub,accent,accentText,line; };
static Pal pal(){
 if(g_dark) return {RGB(15,23,32),RGB(19,30,43),RGB(14,116,180),RGB(56,189,248),RGB(27,41,58),RGB(23,58,86),RGB(56,189,248),RGB(241,245,249),RGB(148,178,205),RGB(56,189,248),RGB(8,47,73),RGB(38,58,78)};
 return {RGB(248,251,255),RGB(234,245,255),RGB(56,189,248),RGB(125,211,252),RGB(255,255,255),RGB(219,242,255),RGB(14,165,233),RGB(15,42,67),RGB(90,125,155),RGB(2,132,199),RGB(255,255,255),RGB(203,230,248)};
}
static COLORREF colBg(){return pal().bg;}
static COLORREF colText(){return pal().text;}
static void roundRect(HDC dc,RECT r,int rad,COLORREF fill,COLORREF border){
 HBRUSH b=CreateSolidBrush(fill); HPEN p=CreatePen(PS_SOLID,1,border);
 HGDIOBJ ob=SelectObject(dc,b),op=SelectObject(dc,p);
 RoundRect(dc,r.left,r.top,r.right,r.bottom,rad,rad);
 SelectObject(dc,ob);SelectObject(dc,op);DeleteObject(b);DeleteObject(p);
}
static COLORREF avatarColor(const std::string&id){
 static const COLORREF c[]={RGB(14,165,233),RGB(99,102,241),RGB(236,72,153),RGB(245,158,11),RGB(16,185,129),RGB(139,92,246),RGB(239,68,68),RGB(20,184,166)};
 unsigned h=0; for(char ch:id)h=h*31+(unsigned char)ch; return c[h%8];
}
static void drawItem(DRAWITEMSTRUCT* d){
 Pal P=pal(); HDC dc=d->hDC; RECT r=d->rcItem; int id=(int)d->CtlID;
 bool pressed=(d->itemState&ODS_SELECTED)!=0;
 // latar panel di belakang tombol
 HBRUSH bg=CreateSolidBrush(id==ID_BURGER||id==ID_HOME||id==ID_RELOAD?P.top2:P.side);
 FillRect(dc,&r,bg);DeleteObject(bg);
 SetBkMode(dc,TRANSPARENT);
 wchar_t txt[256]; GetWindowTextW(d->hwndItem,txt,256);
 if(id>=ID_ACCT&&id<ID_ACCT+500){
   int idx=id-ID_ACCT; bool sel=idx==g_current;
   RECT card{r.left+2,r.top+2,r.right-2,r.bottom-2};
   roundRect(dc,card,16,sel?P.sel:P.card,sel?P.selBorder:P.line);
   if(sel){RECT a{card.left,card.top+10,card.left+4,card.bottom-10};HBRUSH b=CreateSolidBrush(P.accent);FillRect(dc,&a,b);DeleteObject(b);}
   // avatar lingkaran + inisial
   RECT av{card.left+12,card.top+9,card.left+48,card.top+45};
   HBRUSH ab=CreateSolidBrush(avatarColor(g_accounts[idx].id));HPEN ap=CreatePen(PS_SOLID,1,avatarColor(g_accounts[idx].id));
   HGDIOBJ ob=SelectObject(dc,ab),op=SelectObject(dc,ap);Ellipse(dc,av.left,av.top,av.right,av.bottom);
   SelectObject(dc,ob);SelectObject(dc,op);DeleteObject(ab);DeleteObject(ap);
   std::wstring name=W(g_accounts[idx].display());
   wchar_t ini[2]={name.empty()?L'?':(wchar_t)towupper(name[0]),0};
   SetTextColor(dc,RGB(255,255,255));SelectObject(dc,g_fontB);
   DrawTextW(dc,ini,-1,&av,DT_CENTER|DT_VCENTER|DT_SINGLELINE);
   RECT nr{card.left+58,card.top+7,card.right-10,card.top+30};
   SetTextColor(dc,P.text);SelectObject(dc,g_fontB);
   DrawTextW(dc,name.c_str(),-1,&nr,DT_LEFT|DT_VCENTER|DT_SINGLELINE|DT_END_ELLIPSIS);
   RECT sr{card.left+58,card.top+30,card.right-10,card.bottom-4};
   std::wstring sub=g_accounts[idx].proxy.empty()?L"Tanpa proxy":L"Proxy aktif";
   if(sel)sub+=L"  ·  aktif";
   SetTextColor(dc,P.sub);SelectObject(dc,g_fontS);
   DrawTextW(dc,sub.c_str(),-1,&sr,DT_LEFT|DT_VCENTER|DT_SINGLELINE);
   return;
 }
 bool primary=(id==ID_ADD);
 bool top=(id==ID_BURGER||id==ID_HOME||id==ID_RELOAD);
 RECT card{r.left+2,r.top+2,r.right-2,r.bottom-2};
 COLORREF fill=primary?P.accent:(top?RGB(255,255,255):P.card);
 if(pressed)fill=primary?P.top1:P.sel;
 roundRect(dc,card,top?12:14,fill,primary?P.accent:P.line);
 SetTextColor(dc,primary?P.accentText:(top?RGB(3,65,105):P.text));
 SelectObject(dc,primary||top?g_fontB:g_font);
 DrawTextW(dc,txt,-1,&card,DT_CENTER|DT_VCENTER|DT_SINGLELINE);
}
static void rebuildSidebar() {
    for (HWND b : g_acctBtns) DestroyWindow(b);
    g_acctBtns.clear();
    if (!g_sidebar) return;
    int y = TOPBAR_H + 18;
    for (size_t i = 0; i < g_accounts.size(); i++) {
        HWND b = mkBtn(g_hwnd, W(g_accounts[i].display()).c_str(), ID_ACCT + (int)i, 12, y, SIDEBAR_W - 24, 56);
        g_acctBtns.push_back(b);
        y += 64;
    }
    layout();
}
static void layout() {
    if (!g_hwnd) return;
    RECT rc; GetClientRect(g_hwnd, &rc);
    int side = g_sidebar ? SIDEBAR_W : 0;
    if (g_title) MoveWindow(g_title, 58, 10, 220, 34, TRUE);
    HWND home=GetDlgItem(g_hwnd,ID_HOME),rel=GetDlgItem(g_hwnd,ID_RELOAD);
    if(home)MoveWindow(home,rc.right-104,9,42,36,TRUE);
    if(rel)MoveWindow(rel,rc.right-54,9,42,36,TRUE);
    if (g_status) MoveWindow(g_status, side + 14, rc.bottom - 25, rc.right - side - 28, 20, TRUE);
    for (int id : {ID_ADD, ID_PROXY, ID_RENAME, ID_DELETE, ID_THEME}) {
        HWND b = GetDlgItem(g_hwnd, id);
        if (!b) continue;
        int idx = id == ID_ADD ? 0 : id == ID_PROXY ? 1 : id == ID_RENAME ? 2 : id == ID_DELETE ? 3 : 4;
        ShowWindow(b, g_sidebar ? SW_SHOW : SW_HIDE);
        MoveWindow(b, 12, rc.bottom - 34 - (5 - idx) * 46, SIDEBAR_W - 24, 40, TRUE);
    }
    RECT web{side, TOPBAR_H, rc.right, rc.bottom - 28};
    for (auto& kv : g_sessions) {
        if (!kv.second.ctrl) continue;
        bool active = g_current >= 0 && g_accounts[g_current].id == kv.first;
        kv.second.ctrl->put_IsVisible(active ? TRUE : FALSE);
        if (active) kv.second.ctrl->put_Bounds(web);
    }
    InvalidateRect(g_hwnd, nullptr, TRUE);
}
static void switchAccount(int idx) {
    if (idx < 0 || idx >= (int)g_accounts.size()) return;
    g_current = idx;
    ensureSession(g_accounts[idx]);
    resumeSession(g_accounts[idx].id);
    for (auto& kv : g_sessions)
        if (kv.first != g_accounts[idx].id && kv.second.ctrl)
            kv.second.ctrl->put_IsVisible(FALSE);
    for (auto& kv : g_sessions)
        if (kv.first != g_accounts[idx].id) suspendSession(kv.first);
    enforceSessionCap(g_accounts[idx].id);
    setStatus(W(g_accounts[idx].display()) + (g_accounts[idx].proxy.empty() ? L"  ·  tanpa proxy" : L"  ·  proxy aktif"));
    rebuildSidebar();
    layout();
    detectIdentity(g_accounts[idx].id);
}

// Dialog input sederhana (modal).
static std::wstring g_inputResult;
static bool g_inputOk = false;
static LRESULT CALLBACK InputProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    if (m == WM_COMMAND) {
        if (LOWORD(w) == IDOK) {
            wchar_t buf[1024]; GetDlgItemTextW(h, 10, buf, 1024);
            g_inputResult = buf; g_inputOk = true; DestroyWindow(h);
        } else if (LOWORD(w) == IDCANCEL) DestroyWindow(h);
    } else if (m == WM_CLOSE) DestroyWindow(h);
    else if (m == WM_DESTROY) { EnableWindow(g_hwnd, TRUE); SetForegroundWindow(g_hwnd); }
    return DefWindowProcW(h, m, w, l);
}
static bool askInput(const wchar_t* title, const wchar_t* hint, const std::wstring& initial, std::wstring& out) {
    static bool reg = false;
    if (!reg) {
        WNDCLASSW wc{}; wc.lpfnWndProc = InputProc; wc.hInstance = g_inst;
        wc.lpszClassName = L"MuseHubInput"; wc.hbrBackground = (HBRUSH)(COLOR_WINDOW + 1);
        RegisterClassW(&wc); reg = true;
    }
    g_inputOk = false; g_inputResult.clear();
    HWND h = CreateWindowExW(WS_EX_DLGMODALFRAME, L"MuseHubInput", title,
        WS_POPUP | WS_CAPTION | WS_SYSMENU, CW_USEDEFAULT, CW_USEDEFAULT, 460, 170,
        g_hwnd, nullptr, g_inst, nullptr);
    CreateWindowExW(0, L"STATIC", hint, WS_CHILD | WS_VISIBLE, 12, 10, 420, 36, h, nullptr, g_inst, nullptr);
    HWND edit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", initial.c_str(),
        WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL, 12, 52, 420, 26, h, (HMENU)10, g_inst, nullptr);
    mkBtn(h, L"OK", IDOK, 250, 92, 84, 30);
    mkBtn(h, L"Batal", IDCANCEL, 344, 92, 84, 30);
    ShowWindow(h, SW_SHOW); SetFocus(edit);
    EnableWindow(g_hwnd, FALSE);
    MSG msg;
    while (IsWindow(h) && GetMessageW(&msg, nullptr, 0, 0)) {
        if (msg.message == WM_KEYDOWN && msg.wParam == VK_RETURN) { SendMessageW(h, WM_COMMAND, IDOK, 0); continue; }
        if (msg.message == WM_KEYDOWN && msg.wParam == VK_ESCAPE) { SendMessageW(h, WM_COMMAND, IDCANCEL, 0); continue; }
        TranslateMessage(&msg); DispatchMessageW(&msg);
    }
    EnableWindow(g_hwnd, TRUE);
    if (g_inputOk) out = g_inputResult;
    return g_inputOk;
}

static LRESULT CALLBACK WndProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_CREATE: {
        g_font=CreateFontW(-15,0,0,0,FW_NORMAL,0,0,0,DEFAULT_CHARSET,0,0,CLEARTYPE_QUALITY,0,L"Segoe UI");
        g_fontB=CreateFontW(-15,0,0,0,FW_SEMIBOLD,0,0,0,DEFAULT_CHARSET,0,0,CLEARTYPE_QUALITY,0,L"Segoe UI");
        g_fontS=CreateFontW(-12,0,0,0,FW_NORMAL,0,0,0,DEFAULT_CHARSET,0,0,CLEARTYPE_QUALITY,0,L"Segoe UI");
        g_fontTitle=CreateFontW(-21,0,0,0,FW_BOLD,0,0,0,DEFAULT_CHARSET,0,0,CLEARTYPE_QUALITY,0,L"Segoe UI");
        mkBtn(h, L"☰", ID_BURGER, 10, 9, 42, 36);
        g_title = CreateWindowExW(0, L"STATIC", L"MuseHub", WS_CHILD | WS_VISIBLE, 58, 10, 220, 34, h, nullptr, g_inst, nullptr);
        SendMessageW(g_title,WM_SETFONT,(WPARAM)g_fontTitle,TRUE);
        mkBtn(h, L"⌂", ID_HOME, 260, 9, 42, 36);
        mkBtn(h, L"⟳", ID_RELOAD, 308, 9, 42, 36);
        mkBtn(h, L"+  Tambah akun", ID_ADD, 12, 0, SIDEBAR_W - 24, 40);
        mkBtn(h, L"🌐  Proxy akun ini", ID_PROXY, 12, 0, SIDEBAR_W - 24, 40);
        mkBtn(h, L"✏  Nama akun", ID_RENAME, 12, 0, SIDEBAR_W - 24, 40);
        mkBtn(h, L"🗑  Hapus akun", ID_DELETE, 12, 0, SIDEBAR_W - 24, 40);
        mkBtn(h, L"◐  Tema gelap / terang", ID_THEME, 12, 0, SIDEBAR_W - 24, 40);
        g_status = CreateWindowExW(0, L"STATIC", L"", WS_CHILD | WS_VISIBLE, 8, 0, 400, 20, h, nullptr, g_inst, nullptr);
        SendMessageW(g_status,WM_SETFONT,(WPARAM)g_fontS,TRUE);
        SetTimer(h, 1, 30000, nullptr); // deteksi nama berkala (jarang = hemat CPU)
        return 0;
    }
    case WM_TIMER:
        if (g_current >= 0 && g_accounts[g_current].detected.empty())
            detectIdentity(g_accounts[g_current].id);
        return 0;
    case WM_SIZE:
        if (w == SIZE_MINIMIZED) {
            // jendela diminimalkan: bekukan semua renderer
            for (auto& kv : g_sessions) {
                if (kv.second.ctrl) kv.second.ctrl->put_IsVisible(FALSE);
                suspendSession(kv.first);
            }
            return 0;
        }
        if (w == SIZE_RESTORED && g_current >= 0)
            resumeSession(g_accounts[g_current].id);
        layout(); return 0;
    case WM_DRAWITEM: drawItem((DRAWITEMSTRUCT*)l); return TRUE;
    case WM_ERASEBKGND: {
        HDC dc = (HDC)w; RECT rc; GetClientRect(h, &rc); Pal P=pal();
        HBRUSH bg = CreateSolidBrush(P.bg); FillRect(dc, &rc, bg); DeleteObject(bg);
        if(g_sidebar){RECT side{0,TOPBAR_H,SIDEBAR_W,rc.bottom};HBRUSH sb=CreateSolidBrush(P.side);FillRect(dc,&side,sb);DeleteObject(sb);
          RECT dv{SIDEBAR_W-1,TOPBAR_H,SIDEBAR_W,rc.bottom};HBRUSH db=CreateSolidBrush(P.line);FillRect(dc,&dv,db);DeleteObject(db);}
        for(int x=0;x<rc.right;x++){int t=rc.right?x*255/rc.right:0;
          COLORREF c=RGB(GetRValue(P.top1)+(GetRValue(P.top2)-GetRValue(P.top1))*t/255,
                         GetGValue(P.top1)+(GetGValue(P.top2)-GetGValue(P.top1))*t/255,
                         GetBValue(P.top1)+(GetBValue(P.top2)-GetBValue(P.top1))*t/255);
          RECT col{x,0,x+1,TOPBAR_H};HBRUSH tb=CreateSolidBrush(c);FillRect(dc,&col,tb);DeleteObject(tb);}
        RECT st{g_sidebar?SIDEBAR_W:0,rc.bottom-28,rc.right,rc.bottom};
        HBRUSH stb=CreateSolidBrush(P.side);FillRect(dc,&st,stb);DeleteObject(stb);
        return 1;
    }
    case WM_CTLCOLORSTATIC: {
        Pal P=pal(); SetBkMode((HDC)w, TRANSPARENT);
        bool title=(HWND)l==g_title;
        SetTextColor((HDC)w, title?RGB(255,255,255):P.sub);
        static HBRUSH br=nullptr; if(br)DeleteObject(br);
        br=CreateSolidBrush(title?P.top2:P.side);
        return (LRESULT)br;
    }
    case WM_COMMAND: {
        int id = LOWORD(w);
        if (id >= ID_ACCT && id < ID_ACCT + 500) { switchAccount(id - ID_ACCT); return 0; }
        switch (id) {
        case ID_BURGER: g_sidebar = !g_sidebar; rebuildSidebar(); layout(); break;
        case ID_THEME: g_dark = !g_dark; saveAccounts(); rebuildSidebar(); layout(); InvalidateRect(h, nullptr, TRUE); break;
        case ID_HOME: case ID_RELOAD: {
            if (g_current >= 0) {
                auto it = g_sessions.find(g_accounts[g_current].id);
                if (it != g_sessions.end() && it->second.web) {
                    if (id == ID_HOME) it->second.web->Navigate(HOME_URL);
                    else it->second.web->Reload();
                }
            }
            break;
        }
        case ID_ADD: {
            Account a; a.id = newId();
            a.name = "Akun " + std::to_string(g_accounts.size() + 1);
            // nama bawaan tidak mengunci deteksi: kosongkan agar terdeteksi
            a.name.clear();
            g_accounts.push_back(a); saveAccounts();
            switchAccount((int)g_accounts.size() - 1);
            break;
        }
        case ID_PROXY: {
            if (g_current < 0) break;
            std::wstring out;
            if (askInput(L"Proxy akun ini",
                    L"Contoh: socks5://host:port, http://host:port, atau host:port:user:pass. Kosong = tanpa proxy. Sesi akun dimuat ulang.",
                    W(g_accounts[g_current].proxy), out)) {
                g_accounts[g_current].proxy = U(out);
                saveAccounts();
                closeSession(g_accounts[g_current].id);
                switchAccount(g_current);
            }
            break;
        }
        case ID_RENAME: {
            if (g_current < 0) break;
            std::wstring out;
            if (askInput(L"Nama akun", L"Kosongkan untuk kembali ke nama terdeteksi otomatis.",
                    W(g_accounts[g_current].name), out)) {
                g_accounts[g_current].name = U(out);
                saveAccounts(); rebuildSidebar();
            }
            break;
        }
        case ID_DELETE: {
            if (g_current < 0) break;
            if (MessageBoxW(h, L"Hapus akun ini dari MuseHub? Sesi login profilnya ikut dihapus.",
                    L"MuseHub", MB_YESNO | MB_ICONQUESTION) == IDYES) {
                std::string idd = g_accounts[g_current].id;
                closeSession(idd);
                g_accounts.erase(g_accounts.begin() + g_current);
                saveAccounts();
                // hapus folder profil
                std::wstring prof = dataDir() + L"\\profiles\\" + W(idd);
                SHFILEOPSTRUCTW op{}; op.wFunc = FO_DELETE;
                std::wstring dbl = prof + L'\0';
                op.pFrom = dbl.c_str();
                op.fFlags = FOF_NO_UI;
                SHFileOperationW(&op);
                g_current = g_accounts.empty() ? -1 : 0;
                if (g_current >= 0) switchAccount(0); else { rebuildSidebar(); layout(); }
            }
            break;
        }
        }
        return 0;
    }
    case WM_DESTROY:
        for (auto& kv : g_sessions) if (kv.second.ctrl) kv.second.ctrl->Close();
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(h, m, w, l);
}

int WINAPI WinMain(HINSTANCE inst, HINSTANCE, LPSTR, int show) {
    g_inst = inst;
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    srand(GetTickCount());
    CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    loadAccounts();
    if (g_accounts.empty()) {
        Account a; a.id = newId(); g_accounts.push_back(a); saveAccounts();
    }
    WNDCLASSW wc{};
    wc.lpfnWndProc = WndProc; wc.hInstance = inst; wc.lpszClassName = L"MuseHubMain";
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    RegisterClassW(&wc);
    g_hwnd = CreateWindowExW(0, L"MuseHubMain", L"MuseHub",
        WS_OVERLAPPEDWINDOW, CW_USEDEFAULT, CW_USEDEFAULT, 1280, 820,
        nullptr, nullptr, inst, nullptr);
    ShowWindow(g_hwnd, show);
    UpdateWindow(g_hwnd);
    switchAccount(0);
    MSG msg;
    while (GetMessageW(&msg, nullptr, 0, 0)) { TranslateMessage(&msg); DispatchMessageW(&msg); }
    CoUninitialize();
    return 0;
}
