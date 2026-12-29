// MuseHub desktop v2.3 — C++ Win32 + WebView2 + GDI+, tanpa framework.
//
// UI disamakan dengan APK MuseHub (referensi utama desain):
//   bar atas sky (☰, judul, avatar+nama akun aktif, ikon tema),
//   sidebar akun (cari, daftar vertikal, + Akun, ☰ Menu),
//   baris status proxy sky-soft, dock bawah sky 5 ikon
//   (beranda, muat ulang, zoom-, zoom+, mode desktop/HP),
//   menu akun klik kanan = long-press di APK.
// Palet warna persis APK (sky terang #A8DDF5, tema bawaan terang seperti APK).
//
// Ringan RAM/CPU: shell digambar native (GDI+), TIDAK ada proses
// browser tambahan untuk UI. Sesi akun WebView2 dibatasi
// MAX_LIVE_SESSIONS, akun nonaktif di-TrySuspend, minimize
// membekukan semua renderer.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#define UNICODE
#define _UNICODE
#include <windows.h>
#include <windowsx.h>
#include <shlobj.h>
#include <shellapi.h>
#include <objbase.h>
#include <objidl.h>
typedef ULONG PROPID;
#include <gdiplus.h>
#include <string>
#include <vector>
#include <map>
#include <memory>
#include <algorithm>
#include <cmath>
#include "WebView2.h"
#include "loader_dll.h"

using namespace Gdiplus;

#ifdef __MINGW32__
__CRT_UUID_DECL(ICoreWebView2EnvironmentOptions,0x2fde08a8,0x1e9a,0x4766,0x8c,0x05,0x95,0xa9,0xce,0xb9,0xd1,0xc5)
__CRT_UUID_DECL(ICoreWebView2ExecuteScriptCompletedHandler,0x49511172,0xcc67,0x4bca,0x99,0x23,0x13,0x71,0x12,0xf4,0xc4,0xcc)
__CRT_UUID_DECL(ICoreWebView2NavigationCompletedEventHandler,0xd33a35bf,0x1c49,0x4f98,0x93,0xab,0x00,0x6e,0x05,0x33,0xfe,0x1c)
__CRT_UUID_DECL(ICoreWebView2CreateCoreWebView2ControllerCompletedHandler,0x6c4819f3,0xc9b7,0x4260,0x81,0x27,0xc9,0xf5,0xbd,0xe7,0xf6,0x8c)
__CRT_UUID_DECL(ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler,0x4e8a3389,0xc9d8,0x4bd2,0xb6,0xb5,0x12,0x4f,0xee,0x6c,0xc1,0x4d)
__CRT_UUID_DECL(ICoreWebView2_3,0xa0d6df20,0x3b92,0x416d,0xaa,0x0c,0x43,0x7a,0x9c,0x72,0x78,0x57)
__CRT_UUID_DECL(ICoreWebView2TrySuspendCompletedHandler,0x00f206a7,0x9d17,0x4605,0x91,0xf6,0x4e,0x8e,0x4d,0xe1,0x92,0xe3)
__CRT_UUID_DECL(ICoreWebView2Settings2,0xee9a0f68,0xf46c,0x4e32,0xac,0x23,0xef,0x8c,0xac,0x22,0x4d,0x2a)
#endif

static const wchar_t* APP_VERSION = L"2.3";
static const wchar_t* HOME_URL = L"https://muse.ai/";
static const wchar_t* MOBILE_UA =
    L"Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
    L"(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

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
static std::string lowerAscii(std::string s) {
    for (auto& c : s) c = (char)tolower((unsigned char)c);
    return s;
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
static bool jsonBool(const std::string& j, const std::string& key, size_t from, bool dflt) {
    std::string pat = "\"" + key + "\"";
    size_t p = j.find(pat, from);
    if (p == std::string::npos) return dflt;
    p = j.find(':', p + pat.size());
    if (p == std::string::npos) return dflt;
    while (p + 1 < j.size() && (j[p + 1] == ' ' || j[p + 1] == '\t')) p++;
    if (j.compare(p + 1, 4, "true") == 0) return true;
    if (j.compare(p + 1, 5, "false") == 0) return false;
    return dflt;
}
static double jsonNum(const std::string& j, const std::string& key, size_t from, double dflt) {
    std::string pat = "\"" + key + "\"";
    size_t p = j.find(pat, from);
    if (p == std::string::npos) return dflt;
    p = j.find(':', p + pat.size());
    if (p == std::string::npos) return dflt;
    return strtod(j.c_str() + p + 1, nullptr);
}

struct Account {
    std::string id;
    std::string name;      // manual, menang atas deteksi
    std::string detected;
    std::string email;
    std::string proxy;
    std::string tag;
    std::string note;
    bool pinned = false;
    bool desktopMode = true;   // desktop: bawaan mode desktop
    double zoom = 1.0;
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
static const int MAX_LIVE_SESSIONS = 2;

static HWND g_hwnd = nullptr;
static HINSTANCE g_inst = nullptr;
static std::vector<Account> g_accounts;
static int g_current = -1;
static bool g_dark = false;   // bawaan terang sky-blue, sama seperti APK
static bool g_sidebar = true;
static double g_sideW = 292;        // lebar sidebar teranimasi (px logis)
static int g_scroll = 0;            // scroll daftar akun (px logis)
static int g_hover = -1, g_press = -1;
static HWND g_search = nullptr;
static std::wstring g_statusText;
static std::map<std::string, Session> g_sessions;
static double g_scale = 1.0;
static int S(double v) { return (int)std::lround(v * g_scale); }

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
    std::string j = "{\"themeV\":1,\"dark\":" + std::string(g_dark ? "true" : "false") +
                    ",\"sidebar\":" + std::string(g_sidebar ? "true" : "false") +
                    ",\"accounts\":[";
    for (size_t i = 0; i < g_accounts.size(); i++) {
        auto& a = g_accounts[i];
        if (i) j += ",";
        char num[64]; wsprintfA(num, "%.3f", a.zoom);
        j += "{\"id\":\"" + jsonEsc(a.id) + "\",\"name\":\"" + jsonEsc(a.name) +
             "\",\"detected\":\"" + jsonEsc(a.detected) + "\",\"email\":\"" + jsonEsc(a.email) +
             "\",\"proxy\":\"" + jsonEsc(a.proxy) + "\",\"tag\":\"" + jsonEsc(a.tag) +
             "\",\"note\":\"" + jsonEsc(a.note) + "\",\"pinned\":" + (a.pinned ? "true" : "false") +
             ",\"desktopMode\":" + (a.desktopMode ? "true" : "false") +
             ",\"zoom\":" + num + "}";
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
    g_dark = (j.find("\"themeV\"") == std::string::npos)
        ? false   // migrasi v2.0: default lama gelap -> terang sky-blue
        : jsonBool(j, "dark", 0, false);
    g_sidebar = jsonBool(j, "sidebar", 0, true);
    size_t pos = 0;
    while (true) {
        size_t p = j.find("\"id\"", pos);
        if (p == std::string::npos) break;
        size_t next = j.find("\"id\"", p + 4);
        std::string chunk = j.substr(p, next == std::string::npos ? std::string::npos : next - p);
        Account a;
        a.id = jsonGet(chunk, "id");
        a.name = jsonGet(chunk, "name");
        a.detected = jsonGet(chunk, "detected");
        a.email = jsonGet(chunk, "email");
        a.proxy = jsonGet(chunk, "proxy");
        a.tag = jsonGet(chunk, "tag");
        a.note = jsonGet(chunk, "note");
        a.pinned = jsonBool(chunk, "pinned", 0, false);
        a.desktopMode = jsonBool(chunk, "desktopMode", 0, true);
        a.zoom = jsonNum(chunk, "zoom", 0, 1.0);
        if (a.zoom < 0.25 || a.zoom > 4) a.zoom = 1.0;
        if (!a.id.empty()) g_accounts.push_back(a);
        pos = p + 4;
    }
}
static std::string newId() {
    char b[32];
    wsprintfA(b, "a%lu%lu", (unsigned long)GetTickCount(), (unsigned long)(rand() % 100000));
    return b;
}
static std::wstring proxyArg(const std::string& p) {
    if (p.empty()) return L"";
    std::string v = p;
    if (v.find("://") == std::string::npos) {
        std::vector<std::string> parts; size_t s = 0;
        while (true) { size_t c = v.find(':', s); if (c == std::string::npos) { parts.push_back(v.substr(s)); break; } parts.push_back(v.substr(s, c - s)); s = c + 1; }
        if (parts.size() == 4) v = "http://" + parts[2] + ":" + parts[3] + "@" + parts[0] + ":" + parts[1];
        else v = "http://" + v;
    }
    return L"--proxy-server=\"" + W(v) + L"\"";
}
static Account* accountById(const std::string& id) {
    for (auto& a : g_accounts) if (a.id == id) return &a;
    return nullptr;
}

// ---------- WebView2 ----------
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
static void refreshUi();
static void switchAccount(int idx);
static void detectIdentity(const std::string& id);
static void setStatus(const std::wstring& s) { g_statusText = s; if (g_hwnd) InvalidateRect(g_hwnd, nullptr, FALSE); }
static void updateStatus() {
    if (g_current < 0 || g_current >= (int)g_accounts.size()) { setStatus(L""); return; }
    auto& a = g_accounts[g_current];
    std::wstring s = a.proxy.empty() ? L"\u25CB Langsung" : L"\u25CF Proxy aktif";
    s += L"  \u00B7  " + W(a.display());
    setStatus(s);
}

// Terapkan zoom + mode desktop/HP (UA) akun ke sesinya.
static void applyDisplaySettings(const Account& a) {
    auto it = g_sessions.find(a.id);
    if (it == g_sessions.end()) return;
    if (it->second.ctrl) it->second.ctrl->put_ZoomFactor(a.zoom);
    if (it->second.web) {
        ICoreWebView2Settings* set = nullptr;
        if (SUCCEEDED(it->second.web->get_Settings(&set)) && set) {
            ICoreWebView2Settings2* set2 = nullptr;
            if (SUCCEEDED(set->QueryInterface(__uuidof(ICoreWebView2Settings2), (void**)&set2)) && set2) {
                set2->put_UserAgent(a.desktopMode ? L"" : MOBILE_UA);
                set2->Release();
            }
            set->Release();
        }
    }
}

struct ScriptDone : CallbackBase<ICoreWebView2ExecuteScriptCompletedHandler> {
    std::string id;
    HRESULT STDMETHODCALLTYPE Invoke(HRESULT hr, LPCWSTR result) override {
        if (SUCCEEDED(hr) && result) {
            std::string r = U(result);
            std::string name = jsonGet(r, "name");
            std::string email = jsonGet(r, "email");
            Account* a = accountById(id);
            if (a) {
                bool changed = false;
                if (!name.empty() && name != "Akun" && a->detected != name) { a->detected = name; changed = true; }
                if (!email.empty() && a->email != email) { a->email = email; changed = true; }
                if (changed) { saveAccounts(); updateStatus(); refreshUi(); }
            }
        }
        return S_OK;
    }
};
static void detectIdentity(const std::string& id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end() || !it->second.web || it->second.suspended) return;
    static const wchar_t* script = LR"JS(
(function(){try{
 var bad=/^(home|search|settings|profile|account|menu|new chat|chats|projects|artifacts)$/i;
 function clean(t){t=(t||'').replace(/\s+/g,' ').trim();return t;}
 var name='';
 var els=document.querySelectorAll('button,a,[role=button]');
 for(var i=0;i<els.length&&!name;i++){var e=els[i];
  var img=e.querySelector('img');
  var hint=((e.getAttribute('aria-label')||'')+' '+(e.className||'')+' '+((img&&(img.alt+' '+img.src))||'')).toLowerCase();
  if(img&&(hint.indexOf('avatar')>=0||hint.indexOf('profile')>=0||hint.indexOf('fbcdn')>=0||hint.indexOf('scontent')>=0)){
   var t=clean(e.innerText||e.textContent);
   if(t&&t.length<60&&!bad.test(t))name=t.split('\n')[0];
   else{var al=clean(e.getAttribute('aria-label'));
    if(al&&!bad.test(al))name=al.replace(/^profile[:\s]*/i,'');}
  }}
 var m=document.body.innerText.match(/[\w.+-]+@[\w-]+\.[\w.]+/);
 return JSON.stringify({name:name,email:m?m[0]:''});
}catch(e){return JSON.stringify({name:'',email:''});}})()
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
        if (s.web) {
            ICoreWebView2Settings* set = nullptr;
            if (SUCCEEDED(s.web->get_Settings(&set)) && set) {
                set->put_IsStatusBarEnabled(FALSE);
                set->put_AreDevToolsEnabled(FALSE);
                set->put_IsBuiltInErrorPageEnabled(TRUE);
                set->Release();
            }
            auto* nav = new NavDone(); nav->id = id;
            EventRegistrationToken tok;
            s.web->add_NavigationCompleted(nav, &tok);
            nav->Release();
        }
        if (Account* a = accountById(id)) applyDisplaySettings(*a);
        if (s.web) s.web->Navigate(HOME_URL);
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
    applyDisplaySettings(g_accounts[idx]);
    updateStatus();
    layout();
    detectIdentity(g_accounts[idx].id);
}

// ---------- Palet persis APK ----------
struct Pal { Color bg, surface, text, muted, accent, chip, sky, skySoft, danger; };
static Pal pal() {
    if (g_dark) return { Color(0xFF121212), Color(0xFF1E1E1E), Color(0xFFF2F2F2),
                         Color(0xFF9E9E9E), Color(0xFF7C9EFF), Color(0xFF2A2A2A),
                         Color(0xFF2E7CA6), Color(0xFF1E4E66), Color(0xFFFF6B6B) };
    return { Color(0xFFFFFFFF), Color(0xFFF5F5F7), Color(0xFF16161A),
             Color(0xFF6B6B70), Color(0xFF2F5BFF), Color(0xFFECECF1),
             Color(0xFFA8DDF5), Color(0xFFD6F0FC), Color(0xFFE5484D) };
}
static Color alpha(Color c, int a) { return Color(a, c.GetR(), c.GetG(), c.GetB()); }

static void fillRound(Graphics& g, RectF r, float rad, Color c) {
    GraphicsPath p;
    float d = rad * 2;
    p.AddArc(r.X, r.Y, d, d, 180, 90);
    p.AddArc(r.GetRight() - d, r.Y, d, d, 270, 90);
    p.AddArc(r.GetRight() - d, r.GetBottom() - d, d, d, 0, 90);
    p.AddArc(r.X, r.GetBottom() - d, d, d, 90, 90);
    p.CloseFigure();
    SolidBrush b(c);
    g.FillPath(&b, &p);
}
static void fillCircle(Graphics& g, RectF r, Color c) {
    SolidBrush b(c); g.FillEllipse(&b, r);
}
static Font* mkFont(float px, bool bold) {
    return new Font(L"Segoe UI", px * (float)g_scale, bold ? FontStyleBold : FontStyleRegular, UnitPixel);
}
static void drawText(Graphics& g, const std::wstring& t, Font& f, Color c, RectF r,
                     StringAlignment ha = StringAlignmentNear, bool ellipsis = true) {
    StringFormat fmt;
    fmt.SetAlignment(ha);
    fmt.SetLineAlignment(StringAlignmentCenter);
    fmt.SetFormatFlags(StringFormatFlagsNoWrap);
    if (ellipsis) fmt.SetTrimming(StringTrimmingEllipsisCharacter);
    SolidBrush b(c);
    g.DrawString(t.c_str(), -1, &f, r, &fmt, &b);
}
static Color avatarColor(const std::string& id, bool second) {
    static const DWORD c[][2] = {
        {0xFF38BDF8,0xFF2563EB},{0xFF818CF8,0xFF6D28D9},{0xFFF472B6,0xFFDB2777},
        {0xFFFBBF24,0xFFF97316},{0xFF34D399,0xFF059669},{0xFFA78BFA,0xFF7C3AED},
        {0xFFF87171,0xFFDC2626},{0xFF2DD4BF,0xFF0D9488}};
    unsigned h = 0; for (char ch : id) h = h * 31 + (unsigned char)ch;
    return Color(c[h % 8][second ? 1 : 0]);
}
static void drawAvatar(Graphics& g, const Account& a, RectF r, float fontPx) {
    LinearGradientBrush br(PointF(r.X, r.Y), PointF(r.GetRight(), r.GetBottom()),
                           avatarColor(a.id, false), avatarColor(a.id, true));
    g.FillEllipse(&br, r);
    std::wstring name = W(a.display());
    wchar_t ini[2] = { name.empty() ? L'?' : (wchar_t)towupper(name[0]), 0 };
    Font f(L"Segoe UI", fontPx * (float)g_scale, FontStyleBold, UnitPixel);
    drawText(g, ini, f, Color(0xFFFFFFFF), r, StringAlignmentCenter, false);
}

// Ikon vektor sederhana (pengganti drawable APK).
static void iconBurger(Graphics& g, RectF r, Color c) {
    Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound);
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2, w = S(9);
    for (int i = -1; i <= 1; i++) g.DrawLine(&p, cx - w, cy + i * S(6), cx + w, cy + i * S(6));
}
static void iconClose(Graphics& g, RectF r, Color c) {
    Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound);
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2, w = S(7);
    g.DrawLine(&p, cx - w, cy - w, cx + w, cy + w);
    g.DrawLine(&p, cx + w, cy - w, cx - w, cy + w);
}
static void iconTheme(Graphics& g, RectF r, Color c) {
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2;
    if (g_dark) { // matahari: ketuk = terang
        Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound);
        float rad = S(7);
        g.DrawEllipse(&p, cx - rad, cy - rad, rad * 2, rad * 2);
        for (int i = 0; i < 8; i++) {
            double a = i * 3.14159265 / 4;
            g.DrawLine(&p, cx + (float)cos(a) * S(11), cy + (float)sin(a) * S(11),
                          cx + (float)cos(a) * S(14), cy + (float)sin(a) * S(14));
        }
    } else { // bulan: ketuk = gelap
        GraphicsPath p;
        p.AddArc(cx - S(11), cy - S(11), (float)S(22), (float)S(22), 100.0f, 220.0f);
        p.AddArc(cx - S(4), cy - S(11), (float)S(22), (float)S(22), 300.0f, -220.0f);
        p.CloseFigure();
        SolidBrush b(c); g.FillPath(&b, &p);
    }
}
static void iconHome(Graphics& g, RectF r, Color c) {
    Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound); p.SetLineJoin(LineJoinRound);
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2;
    PointF pts[] = { {cx - S(10), cy + S(1)}, {cx, cy - S(10)}, {cx + S(10), cy + S(1)} };
    g.DrawLines(&p, pts, 3);
    g.DrawLine(&p, cx - S(7), cy - S(2), cx - S(7), cy + S(10));
    g.DrawLine(&p, cx + S(7), cy - S(2), cx + S(7), cy + S(10));
    g.DrawLine(&p, cx - S(7), cy + S(10), cx + S(7), cy + S(10));
}
static void iconReload(Graphics& g, RectF r, Color c) {
    Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound); p.SetLineJoin(LineJoinRound);
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2, rad = S(10);
    g.DrawArc(&p, cx - rad, cy - rad, rad * 2, rad * 2, -40, 300);
    float ax = cx + rad * 0.77f, ay = cy - rad * 0.64f;
    PointF pts[] = { {ax - S(7), ay - S(1)}, {ax, ay}, {ax - S(1), ay + S(7)} };
    g.DrawLines(&p, pts, 3);
}
static void iconZoom(Graphics& g, RectF r, Color c, bool plus) {
    Pen p(c, 2.0f * (float)g_scale); p.SetStartCap(LineCapRound); p.SetEndCap(LineCapRound);
    float cx = r.X + r.Width / 2 - S(2), cy = r.Y + r.Height / 2 - S(2), rad = S(8);
    g.DrawEllipse(&p, cx - rad, cy - rad, rad * 2, rad * 2);
    g.DrawLine(&p, cx + rad * 0.7f, cy + rad * 0.7f, cx + S(12), cy + S(12));
    g.DrawLine(&p, cx - S(4), cy, cx + S(4), cy);
    if (plus) g.DrawLine(&p, cx, cy - S(4), cx, cy + S(4));
}
static void iconMonitor(Graphics& g, RectF r, Color c, bool phone) {
    Pen p(c, 2.0f * (float)g_scale); p.SetLineJoin(LineJoinRound);
    float cx = r.X + r.Width / 2, cy = r.Y + r.Height / 2;
    if (phone) {
        g.DrawRectangle(&p, cx - S(6), cy - S(11), (float)S(12), (float)S(22));
        SolidBrush b(c); g.FillEllipse(&b, cx - S(1.5f), cy + S(7), (float)S(3), (float)S(3));
    } else {
        g.DrawRectangle(&p, cx - S(12), cy - S(9), (float)S(24), (float)S(16));
        g.DrawLine(&p, cx, cy + S(7), cx, cy + S(11));
        g.DrawLine(&p, cx - S(6), cy + S(11), cx + S(6), cy + S(11));
    }
}

// ---------- Layout & hit-test ----------
enum Hit { HIT_NONE = 0, HIT_BURGER, HIT_THEME, HIT_CLOSE_SIDE, HIT_ADD, HIT_MENU,
           HIT_DOCK = 100, HIT_ACCT = 1000 };
struct UiRects {
    int W = 0, H = 0;
    RectF topBar, status, dock, sidebar, burger, theme, closeSide, add, menu;
    RectF dockBtn[5];
    std::vector<int> visible;          // indeks akun terlihat (filter+pin)
    std::vector<RectF> rows;           // sejajar visible
    RectF searchBox, listArea;
};
static const double TOPBAR_H = 52, STATUS_H = 26, DOCK_H = 58, SIDE_W = 292;

static std::vector<int> visibleAccounts() {
    std::string q;
    if (g_search) {
        wchar_t buf[256]; GetWindowTextW(g_search, buf, 256);
        q = lowerAscii(U(buf));
    }
    std::vector<int> idx;
    for (size_t i = 0; i < g_accounts.size(); i++) {
        auto& a = g_accounts[i];
        if (q.empty() ||
            lowerAscii(a.name).find(q) != std::string::npos ||
            lowerAscii(a.display()).find(q) != std::string::npos ||
            lowerAscii(a.detected).find(q) != std::string::npos ||
            lowerAscii(a.email).find(q) != std::string::npos ||
            lowerAscii(a.tag).find(q) != std::string::npos ||
            lowerAscii(a.note).find(q) != std::string::npos)
            idx.push_back((int)i);
    }
    std::stable_sort(idx.begin(), idx.end(),
                     [](int x, int y) { return g_accounts[x].pinned > g_accounts[y].pinned; });
    return idx;
}
static UiRects uiRects() {
    UiRects u;
    RECT rc; GetClientRect(g_hwnd, &rc);
    u.W = rc.right; u.H = rc.bottom;
    float top = S(TOPBAR_H), status = S(STATUS_H), dock = S(DOCK_H);
    float side = S(g_sideW);
    u.topBar = RectF(0, 0, (float)u.W, top);
    u.dock = RectF(0, u.H - dock, (float)u.W, dock);
    u.status = RectF(0, u.H - dock - status, (float)u.W, status);
    u.sidebar = RectF(0, top, side, u.H - top - status - dock);
    u.burger = RectF(S(6), S(4), S(44), top - S(8));
    u.theme = RectF(u.W - S(54), S(4), S(48), top - S(8));
    // sidebar isi
    float pad = S(10);
    u.closeSide = RectF(side - S(46), top + S(6), S(40), S(40));
    u.searchBox = RectF(pad, top + S(54), side - pad * 2, S(38));
    float listTop = top + S(100);
    float bottomBtns = S(42 + 6 + 44 + 10);
    u.listArea = RectF(0, listTop, side, u.sidebar.GetBottom() - bottomBtns - listTop);
    u.add = RectF(pad, u.sidebar.GetBottom() - S(10) - S(44) - S(6) - S(42), side - pad * 2, S(42));
    u.menu = RectF(pad, u.sidebar.GetBottom() - S(10) - S(44), side - pad * 2, S(44));
    u.visible = visibleAccounts();
    float y = listTop - S(g_scroll);
    for (size_t i = 0; i < u.visible.size(); i++) {
        u.rows.push_back(RectF(S(8), y, side - S(16), S(62)));
        y += S(66);
    }
    // dock 5 tombol sama lebar
    float bw = (float)u.W / 5;
    for (int i = 0; i < 5; i++)
        u.dockBtn[i] = RectF(bw * i + S(4), u.dock.Y + S(3), bw - S(8), dock - S(7));
    return u;
}
static bool inRect(RectF r, int x, int y) {
    return x >= r.X && x < r.GetRight() && y >= r.Y && y < r.GetBottom();
}
static int hitTest(int x, int y, int* acctIdx = nullptr) {
    UiRects u = uiRects();
    if (inRect(u.burger, x, y)) return HIT_BURGER;
    if (inRect(u.theme, x, y)) return HIT_THEME;
    for (int i = 0; i < 5; i++) if (inRect(u.dockBtn[i], x, y)) return HIT_DOCK + i;
    if (g_sideW > 40) {
        if (inRect(u.closeSide, x, y)) return HIT_CLOSE_SIDE;
        if (inRect(u.add, x, y)) return HIT_ADD;
        if (inRect(u.menu, x, y)) return HIT_MENU;
        if (inRect(u.listArea, x, y)) {
            for (size_t i = 0; i < u.rows.size(); i++)
                if (inRect(u.rows[i], x, y)) {
                    if (acctIdx) *acctIdx = u.visible[i];
                    return HIT_ACCT + u.visible[i];
                }
        }
    }
    return HIT_NONE;
}
static void layout() {
    if (!g_hwnd) return;
    UiRects u = uiRects();
    if (g_search) {
        bool show = g_sideW > 120;
        ShowWindow(g_search, show ? SW_SHOW : SW_HIDE);
        if (show) MoveWindow(g_search, (int)u.searchBox.X + S(12), (int)u.searchBox.Y + S(8),
                             (int)u.searchBox.Width - S(24), S(22), TRUE);
    }
    RECT web{ (int)S(g_sideW), S(TOPBAR_H), u.W, u.H - S(STATUS_H) - S(DOCK_H) };
    for (auto& kv : g_sessions) {
        if (!kv.second.ctrl) continue;
        bool active = g_current >= 0 && g_accounts[g_current].id == kv.first;
        kv.second.ctrl->put_IsVisible(active ? TRUE : FALSE);
        if (active) kv.second.ctrl->put_Bounds(web);
    }
    InvalidateRect(g_hwnd, nullptr, FALSE);
}
static void refreshUi() { layout(); }

// ---------- Gambar jendela utama (sejajar APK) ----------
static void paintMain(HDC dc) {
    UiRects u = uiRects();
    Pal P = pal();
    Graphics g(dc);
    g.SetSmoothingMode(SmoothingModeAntiAlias);
    g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);

    SolidBrush bg(P.bg); g.FillRectangle(&bg, 0, 0, u.W, u.H);

    // Sidebar (surface) — digambar sebelum bar atas/dock
    if (g_sideW > 1) {
        SolidBrush sb(P.surface);
        g.FillRectangle(&sb, u.sidebar);
        // bayangan tepi kanan sidebar
        for (int i = 0; i < 6; i++) {
            SolidBrush sh(Color(28 - i * 4, 0, 0, 0));
            g.FillRectangle(&sh, u.sidebar.GetRight() + i, u.sidebar.Y, 1.0f, u.sidebar.Height);
        }
        std::unique_ptr<Font> fHead(mkFont(21, true)), fName(mkFont(15, false)),
            fNameB(mkFont(15, true)), fSub(mkFont(12, false)), fMail(mkFont(11, false)),
            fBtn(mkFont(14, false));
        drawText(g, L"Akun", *fHead, P.text,
                 RectF(S(14), u.sidebar.Y + S(8), u.sidebar.Width - S(70), S(36)));
        if (g_hover == HIT_CLOSE_SIDE) fillRound(g, u.closeSide, S(20), P.chip);
        iconClose(g, u.closeSide, P.text);
        // kotak cari pill chip
        fillRound(g, u.searchBox, S(18), P.chip);
        // daftar akun
        Region clip(Rect((int)u.listArea.X, (int)u.listArea.Y,
                         (int)u.listArea.Width, (int)u.listArea.Height));
        g.SetClip(&clip);
        for (size_t i = 0; i < u.visible.size(); i++) {
            int idx = u.visible[i];
            Account& a = g_accounts[idx];
            RectF row = u.rows[i];
            if (row.GetBottom() < u.listArea.Y || row.Y > u.listArea.GetBottom()) continue;
            bool active = idx == g_current;
            if (active) fillRound(g, row, S(14), P.chip);
            else if (g_hover == HIT_ACCT + idx) fillRound(g, row, S(14), alpha(P.chip, 140));
            RectF av(row.X + S(8), row.Y + S(10), S(42), S(42));
            drawAvatar(g, a, av, 17);
            float tx = row.X + S(60);
            float tw = row.Width - S(60) - (active ? S(30) : S(10));
            std::wstring name = (a.pinned ? L"\U0001F4CC " : L"") + W(a.display());
            if (!a.tag.empty()) name += L" \u00B7 " + W(a.tag);
            bool hasMail = !a.email.empty();
            drawText(g, name, active ? *fNameB : *fName, P.text,
                     RectF(tx, row.Y + (hasMail ? S(4) : S(10)), tw, S(22)));
            std::wstring proxy = a.proxy.empty() ? L"\u25CB Langsung" : L"\u25CF Proxy aktif";
            if (!a.note.empty()) proxy += L"  \u00B7  " + W(a.note);
            drawText(g, proxy, *fSub, P.muted,
                     RectF(tx, row.Y + (hasMail ? S(25) : S(33)), tw, S(18)));
            if (hasMail)
                drawText(g, W(a.email), *fMail, P.muted, RectF(tx, row.Y + S(42), tw, S(16)));
            if (active) {
                Font fCheck(L"Segoe UI", 16 * (float)g_scale, FontStyleBold, UnitPixel);
                drawText(g, L"\u2713", fCheck, P.accent,
                         RectF(row.GetRight() - S(30), row.Y, S(24), row.Height),
                         StringAlignmentCenter, false);
            }
        }
        g.ResetClip();
        // tombol bawah sidebar: + Akun, ☰ Menu (chip radius 18 seperti APK)
        if (g_hover == HIT_ADD) fillRound(g, u.add, S(18), alpha(P.accent, 46));
        else fillRound(g, u.add, S(18), P.chip);
        drawText(g, L"+ Akun", *fBtn, P.text, u.add, StringAlignmentCenter, false);
        if (g_hover == HIT_MENU) fillRound(g, u.menu, S(18), alpha(P.accent, 46));
        else fillRound(g, u.menu, S(18), P.chip);
        drawText(g, L"\u2630  Menu", *fBtn, P.text, u.menu, StringAlignmentCenter, false);
    }

    // Bar atas sky: ☰ MuseHub avatar+nama aktif ... ikon tema
    {
        SolidBrush sky(P.sky); g.FillRectangle(&sky, u.topBar);
        if (g_hover == HIT_BURGER) fillRound(g, u.burger, S(22), P.skySoft);
        iconBurger(g, u.burger, P.text);
        std::unique_ptr<Font> fTitle(mkFont(16, true)), fActive(mkFont(13, false));
        drawText(g, L"MuseHub", *fTitle, P.text,
                 RectF(S(56), 0, S(110), u.topBar.Height));
        if (g_current >= 0) {
            Account& a = g_accounts[g_current];
            RectF av(S(172), (u.topBar.Height - S(30)) / 2, S(30), S(30));
            drawAvatar(g, a, av, 13);
            drawText(g, W(a.display()), *fActive, P.text,
                     RectF(S(208), 0, u.W - S(208) - S(60), u.topBar.Height));
        }
        if (g_hover == HIT_THEME) fillRound(g, u.theme, S(22), P.skySoft);
        iconTheme(g, u.theme, P.text);
    }

    // Baris status sky-soft
    {
        SolidBrush ss(P.skySoft); g.FillRectangle(&ss, u.status);
        std::unique_ptr<Font> fStatus(mkFont(11, false));
        drawText(g, g_statusText, *fStatus, P.muted,
                 RectF(S(12), u.status.Y, u.W - S(24), u.status.Height));
    }

    // Dock bawah sky: 5 ikon sama lebar
    {
        SolidBrush sky(P.sky); g.FillRectangle(&sky, u.dock);
        bool desktop = g_current >= 0 && g_accounts[g_current].desktopMode;
        for (int i = 0; i < 5; i++) {
            RectF b = u.dockBtn[i];
            bool activeMode = (i == 4 && desktop);
            if (g_hover == HIT_DOCK + i || g_press == HIT_DOCK + i || activeMode)
                fillRound(g, b, S(24), P.skySoft);
            Color c = activeMode ? P.accent : P.text;
            if (i == 0) iconHome(g, b, c);
            else if (i == 1) iconReload(g, b, c);
            else if (i == 2) iconZoom(g, b, c, false);
            else if (i == 3) iconZoom(g, b, c, true);
            else iconMonitor(g, b, c, desktop);
        }
    }
}

// ---------- Menu popup modern (klik kanan akun = long-press APK) ----------
struct MenuItem { std::wstring label; int action; bool danger = false; };
struct MenuData {
    std::wstring title;
    std::vector<MenuItem> items;
    int account = -1;      // -1 = menu utama
    int hover = -1;
};
static MenuData g_menu;
static HWND g_menuWnd = nullptr;
static void doAccountAction(int idx, int action);
static void doMainAction(int action);

static LRESULT CALLBACK MenuProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_PAINT: {
        PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps);
        RECT rc; GetClientRect(h, &rc);
        HDC mem = CreateCompatibleDC(dc);
        HBITMAP bmp = CreateCompatibleBitmap(dc, rc.right, rc.bottom);
        HGDIOBJ old = SelectObject(mem, bmp);
        {
            Graphics g(mem);
            g.SetSmoothingMode(SmoothingModeAntiAlias);
            g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);
            Pal P = pal();
            SolidBrush bg(P.surface); g.FillRectangle(&bg, 0, 0, rc.right, rc.bottom);
            std::unique_ptr<Font> fTitle(mkFont(13, true)), fItem(mkFont(14, false));
            drawText(g, g_menu.title, *fTitle, P.muted,
                     RectF(S(16), S(6), rc.right - S(32), S(30)));
            Pen line(P.chip, 1);
            g.DrawLine(&line, S(12), S(38), rc.right - S(12), S(38));
            for (size_t i = 0; i < g_menu.items.size(); i++) {
                RectF r(S(6), S(44) + (float)i * S(38), rc.right - S(12), S(36));
                if ((int)i == g_menu.hover) fillRound(g, r, S(10), P.chip);
                drawText(g, g_menu.items[i].label, *fItem,
                         g_menu.items[i].danger ? P.danger : P.text,
                         RectF(r.X + S(12), r.Y, r.Width - S(24), r.Height));
            }
        }
        BitBlt(dc, 0, 0, rc.right, rc.bottom, mem, 0, 0, SRCCOPY);
        SelectObject(mem, old); DeleteObject(bmp); DeleteDC(mem);
        EndPaint(h, &ps);
        return 0;
    }
    case WM_MOUSEMOVE: {
        int y = GET_Y_LPARAM(l);
        int idx = (y - S(44)) / S(38);
        if (idx < 0 || idx >= (int)g_menu.items.size()) idx = -1;
        if (idx != g_menu.hover) { g_menu.hover = idx; InvalidateRect(h, nullptr, FALSE); }
        return 0;
    }
    case WM_LBUTTONUP: {
        int y = GET_Y_LPARAM(l);
        int idx = (y - S(44)) / S(38);
        int account = g_menu.account;
        int action = (idx >= 0 && idx < (int)g_menu.items.size()) ? g_menu.items[idx].action : -1;
        DestroyWindow(h);
        if (action >= 0) {
            if (account >= 0) doAccountAction(account, action);
            else doMainAction(action);
        }
        return 0;
    }
    case WM_KEYDOWN:
        if (w == VK_ESCAPE) DestroyWindow(h);
        return 0;
    case WM_ACTIVATE:
        if (LOWORD(w) == WA_INACTIVE) DestroyWindow(h);
        return 0;
    case WM_DESTROY:
        if (g_menuWnd == h) g_menuWnd = nullptr;
        return 0;
    }
    return DefWindowProcW(h, m, w, l);
}
static void showMenu(int screenX, int screenY, MenuData data) {
    if (g_menuWnd) DestroyWindow(g_menuWnd);
    g_menu = std::move(data);
    g_menu.hover = -1;
    static bool reg = false;
    if (!reg) {
        WNDCLASSW wc{}; wc.lpfnWndProc = MenuProc; wc.hInstance = g_inst;
        wc.lpszClassName = L"MuseHubMenu"; wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        wc.style = CS_DROPSHADOW;
        RegisterClassW(&wc); reg = true;
    }
    int w = S(272), h = S(44) + (int)g_menu.items.size() * S(38) + S(8);
    RECT work; SystemParametersInfoW(SPI_GETWORKAREA, 0, &work, 0);
    if (screenX + w > work.right) screenX = work.right - w - S(4);
    if (screenY + h > work.bottom) screenY = work.bottom - h - S(4);
    if (screenX < work.left) screenX = work.left + S(4);
    if (screenY < work.top) screenY = work.top + S(4);
    g_menuWnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW, L"MuseHubMenu", L"",
        WS_POPUP, screenX, screenY, w, h, g_hwnd, nullptr, g_inst, nullptr);
    HRGN rgn = CreateRoundRectRgn(0, 0, w + 1, h + 1, S(16), S(16));
    SetWindowRgn(g_menuWnd, rgn, TRUE);
    ShowWindow(g_menuWnd, SW_SHOW);
    SetForegroundWindow(g_menuWnd);
    SetFocus(g_menuWnd);
}
// Menu akun: isi sama dengan long-press APK (tanpa shortcut layar utama,
// tidak relevan di desktop).
static void showAccountMenu(int idx, int sx, int sy) {
    if (idx < 0 || idx >= (int)g_accounts.size()) return;
    Account& a = g_accounts[idx];
    MenuData d;
    d.title = W(a.display());
    d.account = idx;
    d.items = {
        { L"Buka akun", 0 },
        { a.pinned ? L"Lepas pin" : L"Pin akun", 1 },
        { L"Ganti nama", 2 },
        { L"Catatan & tag", 3 },
        { L"Proxy untuk akun ini", 4 },
        { a.desktopMode ? L"Matikan mode desktop" : L"Nyalakan mode desktop", 5 },
        { L"Geser ke atas", 6 },
        { L"Geser ke bawah", 7 },
        { L"Paling atas", 8 },
        { L"Paling bawah", 9 },
        { L"Hapus akun", 10, true },
    };
    showMenu(sx, sy, std::move(d));
}
static void showMainMenu(int sx, int sy) {
    MenuData d;
    d.title = L"Menu";
    d.account = -1;
    d.items = {
        { L"Proxy untuk akun aktif", 0 },
        { g_dark ? L"Tema terang" : L"Tema gelap", 1 },
        { L"Tentang MuseHub", 2 },
    };
    showMenu(sx, sy, std::move(d));
}

// ---------- Dialog modern (gaya APK: surface, chip, aksen) ----------
struct DialogData {
    std::wstring title, message, okText = L"Simpan";
    bool danger = false;
    std::vector<std::wstring> labels;
    std::vector<std::wstring> values;   // awal -> hasil
    std::vector<HWND> edits;
    bool ok = false;
    int hover = -1;                     // 0 batal, 1 ok
};
static DialogData* g_dlg = nullptr;
static RectF dlgBtnRect(HWND h, int which) {
    RECT rc; GetClientRect(h, &rc);
    float y = rc.bottom - S(58);
    if (which == 1) return RectF(rc.right - S(128), y, S(112), S(40));
    return RectF(rc.right - S(128) - S(104), y, S(92), S(40));
}
static LRESULT CALLBACK DialogProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    DialogData* d = g_dlg;
    switch (m) {
    case WM_PAINT: {
        PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps);
        RECT rc; GetClientRect(h, &rc);
        HDC mem = CreateCompatibleDC(dc);
        HBITMAP bmp = CreateCompatibleBitmap(dc, rc.right, rc.bottom);
        HGDIOBJ old = SelectObject(mem, bmp);
        {
            Graphics g(mem);
            g.SetSmoothingMode(SmoothingModeAntiAlias);
            g.SetTextRenderingHint(TextRenderingHintClearTypeGridFit);
            Pal P = pal();
            SolidBrush bg(P.surface); g.FillRectangle(&bg, 0, 0, rc.right, rc.bottom);
            std::unique_ptr<Font> fTitle(mkFont(17, true)), fMsg(mkFont(13, false)),
                fLabel(mkFont(12, true)), fBtn(mkFont(14, true));
            drawText(g, d->title, *fTitle, P.text, RectF(S(20), S(14), rc.right - S(40), S(30)));
            float y = S(48);
            if (!d->message.empty()) {
                StringFormat fmt; fmt.SetTrimming(StringTrimmingWord);
                SolidBrush mb(P.muted);
                g.DrawString(d->message.c_str(), -1, fMsg.get(),
                             RectF(S(20), y, rc.right - S(40), S(44)), &fmt, &mb);
                y += S(46);
            }
            for (size_t i = 0; i < d->labels.size(); i++) {
                drawText(g, d->labels[i], *fLabel, P.muted,
                         RectF(S(20), y, rc.right - S(40), S(20)));
                fillRound(g, RectF(S(20), y + S(22), rc.right - S(40), S(40)), S(12), P.chip);
                y += S(72);
            }
            RectF cancel = dlgBtnRect(h, 0), ok = dlgBtnRect(h, 1);
            fillRound(g, cancel, S(18), d->hover == 0 ? alpha(P.accent, 60) : P.chip);
            drawText(g, L"Batal", *fBtn, P.text, cancel, StringAlignmentCenter, false);
            fillRound(g, ok, S(18), d->danger ? P.danger : P.accent);
            drawText(g, d->okText, *fBtn, Color(0xFFFFFFFF), ok, StringAlignmentCenter, false);
        }
        BitBlt(dc, 0, 0, rc.right, rc.bottom, mem, 0, 0, SRCCOPY);
        SelectObject(mem, old); DeleteObject(bmp); DeleteDC(mem);
        EndPaint(h, &ps);
        return 0;
    }
    case WM_CTLCOLOREDIT: {
        Pal P = pal();
        SetBkColor((HDC)w, RGB(P.chip.GetR(), P.chip.GetG(), P.chip.GetB()));
        SetTextColor((HDC)w, RGB(P.text.GetR(), P.text.GetG(), P.text.GetB()));
        static HBRUSH br = nullptr;
        if (br) DeleteObject(br);
        br = CreateSolidBrush(RGB(P.chip.GetR(), P.chip.GetG(), P.chip.GetB()));
        return (LRESULT)br;
    }
    case WM_MOUSEMOVE: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        int hov = inRect(dlgBtnRect(h, 1), x, y) ? 1 : inRect(dlgBtnRect(h, 0), x, y) ? 0 : -1;
        if (hov != d->hover) { d->hover = hov; InvalidateRect(h, nullptr, FALSE); }
        return 0;
    }
    case WM_LBUTTONUP: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        if (inRect(dlgBtnRect(h, 1), x, y)) SendMessageW(h, WM_COMMAND, IDOK, 0);
        else if (inRect(dlgBtnRect(h, 0), x, y)) SendMessageW(h, WM_COMMAND, IDCANCEL, 0);
        return 0;
    }
    case WM_COMMAND:
        if (LOWORD(w) == IDOK) {
            for (size_t i = 0; i < d->edits.size(); i++) {
                wchar_t buf[1024]; GetWindowTextW(d->edits[i], buf, 1024);
                d->values[i] = buf;
            }
            d->ok = true; DestroyWindow(h);
        } else if (LOWORD(w) == IDCANCEL) DestroyWindow(h);
        return 0;
    case WM_CLOSE: DestroyWindow(h); return 0;
    case WM_DESTROY: EnableWindow(g_hwnd, TRUE); SetForegroundWindow(g_hwnd); return 0;
    }
    return DefWindowProcW(h, m, w, l);
}
static bool showDialog(DialogData& d) {
    static bool reg = false;
    if (!reg) {
        WNDCLASSW wc{}; wc.lpfnWndProc = DialogProc; wc.hInstance = g_inst;
        wc.lpszClassName = L"MuseHubDialog"; wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        wc.style = CS_DROPSHADOW;
        RegisterClassW(&wc); reg = true;
    }
    int w = S(460);
    int h = S(48) + (d.message.empty() ? 0 : S(46)) + (int)d.labels.size() * S(72) + S(74);
    RECT pr; GetWindowRect(g_hwnd, &pr);
    int x = pr.left + ((pr.right - pr.left) - w) / 2;
    int y = pr.top + ((pr.bottom - pr.top) - h) / 2;
    g_dlg = &d;
    HWND hwnd = CreateWindowExW(WS_EX_TOPMOST, L"MuseHubDialog", d.title.c_str(),
        WS_POPUP, x, y, w, h, g_hwnd, nullptr, g_inst, nullptr);
    HRGN rgn = CreateRoundRectRgn(0, 0, w + 1, h + 1, S(20), S(20));
    SetWindowRgn(hwnd, rgn, TRUE);
    float ey = S(48) + (d.message.empty() ? 0 : S(46));
    HFONT font = CreateFontW(-S(14), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                             0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");
    for (size_t i = 0; i < d.labels.size(); i++) {
        HWND edit = CreateWindowExW(0, L"EDIT", d.values[i].c_str(),
            WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL,
            S(32), (int)ey + S(22) + S(9), w - S(64), S(22),
            hwnd, nullptr, g_inst, nullptr);
        SendMessageW(edit, WM_SETFONT, (WPARAM)font, TRUE);
        d.edits.push_back(edit);
        ey += S(72);
    }
    ShowWindow(hwnd, SW_SHOW);
    if (!d.edits.empty()) { SetFocus(d.edits[0]); SendMessageW(d.edits[0], EM_SETSEL, 0, -1); }
    else SetFocus(hwnd);
    EnableWindow(g_hwnd, FALSE);
    MSG msg;
    while (IsWindow(hwnd) && GetMessageW(&msg, nullptr, 0, 0)) {
        if (msg.message == WM_KEYDOWN && msg.wParam == VK_RETURN) { SendMessageW(hwnd, WM_COMMAND, IDOK, 0); continue; }
        if (msg.message == WM_KEYDOWN && msg.wParam == VK_ESCAPE) { SendMessageW(hwnd, WM_COMMAND, IDCANCEL, 0); continue; }
        TranslateMessage(&msg); DispatchMessageW(&msg);
    }
    EnableWindow(g_hwnd, TRUE);
    DeleteObject(font);
    g_dlg = nullptr;
    return d.ok;
}

// ---------- Aksi ----------
static void moveAccount(int idx, int delta) {
    int to = idx + delta;
    if (to < 0 || to >= (int)g_accounts.size()) return;
    std::swap(g_accounts[idx], g_accounts[to]);
    if (g_current == idx) g_current = to;
    else if (g_current == to) g_current = idx;
    saveAccounts(); refreshUi();
}
static void moveAccountToEdge(int idx, bool top) {
    if (idx < 0 || idx >= (int)g_accounts.size()) return;
    std::string curId = g_current >= 0 ? g_accounts[g_current].id : "";
    Account a = g_accounts[idx];
    g_accounts.erase(g_accounts.begin() + idx);
    if (top) g_accounts.insert(g_accounts.begin(), a);
    else g_accounts.push_back(a);
    for (size_t i = 0; i < g_accounts.size(); i++)
        if (g_accounts[i].id == curId) g_current = (int)i;
    saveAccounts(); refreshUi();
}
static void editProxy(int idx) {
    if (idx < 0 || idx >= (int)g_accounts.size()) return;
    DialogData d;
    d.title = L"Proxy untuk akun ini";
    d.message = L"Contoh: socks5://host:port, http://host:port, atau host:port:user:pass. Kosong = langsung tanpa proxy. Sesi akun dimuat ulang.";
    d.labels = { L"Proxy" };
    d.values = { W(g_accounts[idx].proxy) };
    if (showDialog(d)) {
        g_accounts[idx].proxy = U(d.values[0]);
        saveAccounts();
        closeSession(g_accounts[idx].id);
        if (idx == g_current) switchAccount(idx);
        updateStatus(); refreshUi();
    }
}
static void doAccountAction(int idx, int action) {
    if (idx < 0 || idx >= (int)g_accounts.size()) return;
    switch (action) {
    case 0: switchAccount(idx); break;
    case 1:
        g_accounts[idx].pinned = !g_accounts[idx].pinned;
        saveAccounts(); refreshUi(); break;
    case 2: {
        DialogData d;
        d.title = L"Ganti nama akun";
        d.message = L"Nama manual tidak ditimpa deteksi nama Muse. Kosongkan untuk kembali memakai nama akun Muse yang terlogin secara otomatis.";
        d.labels = { L"Nama akun" };
        d.values = { W(g_accounts[idx].name) };
        if (showDialog(d)) {
            g_accounts[idx].name = U(d.values[0]);
            saveAccounts(); updateStatus(); refreshUi();
        }
        break;
    }
    case 3: {
        DialogData d;
        d.title = L"Catatan & tag \u2014 " + W(g_accounts[idx].display());
        d.labels = { L"Tag, mis. kerja / pribadi", L"Catatan bebas" };
        d.values = { W(g_accounts[idx].tag), W(g_accounts[idx].note) };
        if (showDialog(d)) {
            g_accounts[idx].tag = U(d.values[0]);
            g_accounts[idx].note = U(d.values[1]);
            saveAccounts(); refreshUi();
        }
        break;
    }
    case 4: editProxy(idx); break;
    case 5: {
        g_accounts[idx].desktopMode = !g_accounts[idx].desktopMode;
        saveAccounts();
        applyDisplaySettings(g_accounts[idx]);
        auto it = g_sessions.find(g_accounts[idx].id);
        if (it != g_sessions.end() && it->second.web && !it->second.suspended)
            it->second.web->Reload();
        setStatus(g_accounts[idx].desktopMode ? L"Mode desktop aktif untuk akun ini"
                                              : L"Mode HP aktif untuk akun ini");
        refreshUi();
        break;
    }
    case 6: moveAccount(idx, -1); break;
    case 7: moveAccount(idx, 1); break;
    case 8: moveAccountToEdge(idx, true); break;
    case 9: moveAccountToEdge(idx, false); break;
    case 10: {
        DialogData d;
        d.title = L"Hapus akun \"" + W(g_accounts[idx].display()) + L"\"?";
        d.message = L"Profil akun ini (cookie dan sesi loginnya) ikut dihapus permanen dari PC ini.";
        d.okText = L"Hapus"; d.danger = true;
        if (showDialog(d)) {
            std::string idd = g_accounts[idx].id;
            bool wasCurrent = idx == g_current;
            closeSession(idd);
            g_accounts.erase(g_accounts.begin() + idx);
            if (g_accounts.empty()) {
                Account a; a.id = newId(); g_accounts.push_back(a);
            }
            saveAccounts();
            std::wstring prof = dataDir() + L"\\profiles\\" + W(idd);
            SHFILEOPSTRUCTW op{}; op.wFunc = FO_DELETE;
            std::wstring dbl = prof + L'\0';
            op.pFrom = dbl.c_str();
            op.fFlags = FOF_NO_UI;
            SHFileOperationW(&op);
            if (wasCurrent) switchAccount(0);
            else {
                if (g_current > idx) g_current--;
                refreshUi();
            }
        }
        break;
    }
    }
}
static void doMainAction(int action) {
    switch (action) {
    case 0: editProxy(g_current); break;
    case 1:
        g_dark = !g_dark; saveAccounts(); refreshUi(); break;
    case 2: {
        DialogData d;
        d.title = L"MuseHub";
        d.message = std::wstring(L"Pengelola banyak akun Muse untuk Windows, sesi dan proxy per akun. Versi ") +
                    APP_VERSION + L". UI disamakan dengan aplikasi Android.";
        d.okText = L"Tutup";
        showDialog(d);
        break;
    }
    }
}
static void dockAction(int i) {
    if (g_current < 0) return;
    Account& a = g_accounts[g_current];
    auto it = g_sessions.find(a.id);
    ICoreWebView2* web = (it != g_sessions.end()) ? it->second.web : nullptr;
    switch (i) {
    case 0: if (web) web->Navigate(HOME_URL); break;
    case 1: if (web) web->Reload(); break;
    case 2: case 3: {
        a.zoom = std::max(0.25, std::min(4.0, a.zoom + (i == 3 ? 0.1 : -0.1)));
        saveAccounts(); applyDisplaySettings(a); updateStatus();
        break;
    }
    case 4: doAccountAction(g_current, 5); break;
    }
}
static void addAccount() {
    DialogData d;
    d.title = L"Tambah akun";
    d.message = L"Kosongkan nama agar mengikuti nama Muse yang terdeteksi otomatis.";
    d.labels = { L"Nama akun, mis. Kerja" };
    d.values = { L"" };
    d.okText = L"Tambah";
    if (showDialog(d)) {
        Account a; a.id = newId();
        a.name = U(d.values[0]);
        g_accounts.push_back(a);
        saveAccounts();
        switchAccount((int)g_accounts.size() - 1);
    }
}
static void setSidebar(bool open) {
    g_sidebar = open;
    saveAccounts();
    SetTimer(g_hwnd, 2, 16, nullptr);   // animasi geser
    layout();
}

// ---------- Jendela utama ----------
static LRESULT CALLBACK WndProc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_CREATE: {
        UINT dpi = GetDpiForWindow(h);
        g_scale = dpi ? dpi / 96.0 : 1.0;
        g_sideW = g_sidebar ? SIDE_W : 0;
        g_search = CreateWindowExW(0, L"EDIT", L"",
            WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL,
            0, 0, 100, 22, h, (HMENU)50, g_inst, nullptr);
        HFONT font = CreateFontW(-S(13), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                                 0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");
        SendMessageW(g_search, WM_SETFONT, (WPARAM)font, TRUE);
        SendMessageW(g_search, EM_SETCUEBANNER, TRUE, (LPARAM)L"Cari akun\u2026");
        SetTimer(h, 1, 30000, nullptr);
        return 0;
    }
    case WM_DPICHANGED: {
        g_scale = HIWORD(w) / 96.0;
        RECT* r = (RECT*)l;
        SetWindowPos(h, nullptr, r->left, r->top, r->right - r->left, r->bottom - r->top,
                     SWP_NOZORDER | SWP_NOACTIVATE);
        layout();
        return 0;
    }
    case WM_TIMER:
        if (w == 1) {
            if (g_current >= 0 && g_accounts[g_current].detected.empty())
                detectIdentity(g_accounts[g_current].id);
        } else if (w == 2) {
            double target = g_sidebar ? SIDE_W : 0;
            double diff = target - g_sideW;
            if (std::abs(diff) < 1) { g_sideW = target; KillTimer(h, 2); }
            else g_sideW += diff * 0.28;
            layout();
        }
        return 0;
    case WM_SIZE:
        if (w == SIZE_MINIMIZED) {
            for (auto& kv : g_sessions) {
                if (kv.second.ctrl) kv.second.ctrl->put_IsVisible(FALSE);
                suspendSession(kv.first);
            }
            return 0;
        }
        if (w == SIZE_RESTORED && g_current >= 0)
            resumeSession(g_accounts[g_current].id);
        layout(); return 0;
    case WM_PAINT: {
        PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps);
        RECT rc; GetClientRect(h, &rc);
        HDC mem = CreateCompatibleDC(dc);
        HBITMAP bmp = CreateCompatibleBitmap(dc, rc.right, rc.bottom);
        HGDIOBJ old = SelectObject(mem, bmp);
        paintMain(mem);
        BitBlt(dc, 0, 0, rc.right, rc.bottom, mem, 0, 0, SRCCOPY);
        SelectObject(mem, old); DeleteObject(bmp); DeleteDC(mem);
        EndPaint(h, &ps);
        return 0;
    }
    case WM_ERASEBKGND: return 1;
    case WM_CTLCOLOREDIT: {
        Pal P = pal();
        SetBkColor((HDC)w, RGB(P.chip.GetR(), P.chip.GetG(), P.chip.GetB()));
        SetTextColor((HDC)w, RGB(P.text.GetR(), P.text.GetG(), P.text.GetB()));
        static HBRUSH br = nullptr;
        if (br) DeleteObject(br);
        br = CreateSolidBrush(RGB(P.chip.GetR(), P.chip.GetG(), P.chip.GetB()));
        return (LRESULT)br;
    }
    case WM_COMMAND:
        if (LOWORD(w) == 50 && HIWORD(w) == EN_CHANGE) { g_scroll = 0; refreshUi(); }
        return 0;
    case WM_MOUSEMOVE: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        int hov = hitTest(x, y);
        if (hov != g_hover) { g_hover = hov; InvalidateRect(h, nullptr, FALSE); }
        TRACKMOUSEEVENT tme{ sizeof(tme), TME_LEAVE, h, 0 };
        TrackMouseEvent(&tme);
        return 0;
    }
    case WM_MOUSELEAVE:
        g_hover = -1; InvalidateRect(h, nullptr, FALSE);
        return 0;
    case WM_LBUTTONDOWN: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        g_press = hitTest(x, y);
        InvalidateRect(h, nullptr, FALSE);
        return 0;
    }
    case WM_LBUTTONUP: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        int acct = -1;
        int hit = hitTest(x, y, &acct);
        g_press = -1;
        InvalidateRect(h, nullptr, FALSE);
        if (hit == HIT_BURGER) setSidebar(!g_sidebar);
        else if (hit == HIT_CLOSE_SIDE) setSidebar(false);
        else if (hit == HIT_THEME) { g_dark = !g_dark; saveAccounts(); refreshUi(); }
        else if (hit == HIT_ADD) addAccount();
        else if (hit == HIT_MENU) {
            UiRects u = uiRects();
            POINT pt{ (int)u.menu.X, (int)u.menu.Y };
            ClientToScreen(h, &pt);
            showMainMenu(pt.x, pt.y - S(44) - 3 * S(38) - S(8));
        }
        else if (hit >= HIT_DOCK && hit < HIT_DOCK + 5) dockAction(hit - HIT_DOCK);
        else if (hit >= HIT_ACCT && acct >= 0) switchAccount(acct);
        return 0;
    }
    case WM_RBUTTONUP: {
        int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l);
        int acct = -1;
        int hit = hitTest(x, y, &acct);
        if (hit >= HIT_ACCT && acct >= 0) {
            POINT pt{ x, y }; ClientToScreen(h, &pt);
            showAccountMenu(acct, pt.x, pt.y);
        }
        return 0;
    }
    case WM_MOUSEWHEEL: {
        POINT pt{ GET_X_LPARAM(l), GET_Y_LPARAM(l) };
        ScreenToClient(h, &pt);
        UiRects u = uiRects();
        if (inRect(u.listArea, pt.x, pt.y)) {
            int delta = GET_WHEEL_DELTA_WPARAM(w);
            int maxScroll = std::max(0, (int)u.visible.size() * 66 - (int)(u.listArea.Height / g_scale));
            g_scroll = std::max(0, std::min(maxScroll, g_scroll - delta / 2));
            InvalidateRect(h, nullptr, FALSE);
        }
        return 0;
    }
    case WM_KEYDOWN:
        if (w == 'B' && (GetKeyState(VK_CONTROL) & 0x8000)) setSidebar(!g_sidebar);
        return 0;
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
    ULONG_PTR gdipToken = 0;
    GdiplusStartupInput gdipInput;
    GdiplusStartup(&gdipToken, &gdipInput, nullptr);
    loadAccounts();
    if (g_accounts.empty()) {
        Account a; a.id = newId(); g_accounts.push_back(a); saveAccounts();
    }
    WNDCLASSW wc{};
    wc.lpfnWndProc = WndProc; wc.hInstance = inst; wc.lpszClassName = L"MuseHubMain";
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.hIcon = LoadIconW(inst, MAKEINTRESOURCEW(1));
    if (!wc.hIcon) wc.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    RegisterClassW(&wc);
    g_hwnd = CreateWindowExW(0, L"MuseHubMain", L"MuseHub",
        WS_OVERLAPPEDWINDOW, CW_USEDEFAULT, CW_USEDEFAULT, 1280, 820,
        nullptr, nullptr, inst, nullptr);
    ShowWindow(g_hwnd, show);
    UpdateWindow(g_hwnd);
    switchAccount(0);
    MSG msg;
    while (GetMessageW(&msg, nullptr, 0, 0)) { TranslateMessage(&msg); DispatchMessageW(&msg); }
    GdiplusShutdown(gdipToken);
    CoUninitialize();
    return 0;
}
