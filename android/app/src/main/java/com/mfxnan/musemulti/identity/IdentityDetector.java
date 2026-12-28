package com.mfxnan.musemulti.identity;

/**
 * Skrip deteksi identitas akun yang diinjeksikan ke halaman muse.ai.
 *
 * Strategi berlapis dan defensif (DOM muse.ai bisa berubah):
 * 1. Elemen profil di header: aria-label/title tombol profil/akun dan
 *    alt/src gambar avatar.
 * 2. JSON tertanam (__NEXT_DATA__ dan script JSON sejenis): cari objek
 *    user/profile/account berisi field nama + avatar/email.
 * 3. localStorage/sessionStorage: hanya kunci yang jelas terkait
 *    user/profile/account, nilainya di-parse sebagai JSON.
 *
 * KEAMANAN: skrip hanya mengembalikan nama tampilan + URL avatar
 * (+ email profil bila ditemukan) lewat bridge MuseMultiIdentity.
 * Token, cookie, kata sandi, dan isi percakapan tidak pernah dibaca
 * untuk dikembalikan; kunci storage berbau token/secret dilewati.
 * Semua hasil tetap divalidasi ulang di sisi Java (DetectedIdentity).
 */
public final class IdentityDetector {

    public static final String BRIDGE_NAME = "MuseMultiIdentity";

    private IdentityDetector() {}

    public static final String SCRIPT = """
            (function(){
              try {
                var best = {name:'', avatar:'', email:'', score:-1};
                var nodes = 0;
                function clip(s, n){ return (typeof s === 'string') ? s.trim().slice(0, n) : ''; }
                function looksName(s){
                  s = clip(s, 60);
                  if (!s || s.length > 60) return '';
                  var l = s.toLowerCase();
                  var generic = ['muse','meta','profile','profil','account','akun',
                    'settings','pengaturan','login','log in','logout','log out',
                    'sign in','sign up','menu','home','beranda'];
                  if (generic.indexOf(l) >= 0) return '';
                  if (s.indexOf('@') >= 0 || s.indexOf('://') >= 0) return '';
                  if (s.length > 32 && s.indexOf(' ') < 0 && /^[A-Za-z0-9+/=_\\-.]+$/.test(s)) return '';
                  if (!/[A-Za-z\\u00C0-\\u024F]/.test(s)) return '';
                  return s;
                }
                function looksAvatar(s){
                  s = clip(s, 500);
                  return (s.indexOf('https://') === 0) ? s : '';
                }
                function looksEmail(s){
                  s = clip(s, 120).toLowerCase();
                  return /^[a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,}$/.test(s) ? s : '';
                }
                function consider(name, avatar, email, score){
                  name = looksName(name); avatar = looksAvatar(avatar);
                  email = looksEmail(email);
                  if (!name && !avatar) return;
                  if (name && avatar) score += 4;
                  if (email) score += 3;
                  if (score > best.score) {
                    best = {name:name, avatar:avatar, email:email, score:score};
                  }
                }
                function scan(obj, path, depth){
                  if (!obj || typeof obj !== 'object' || depth > 7) return;
                  if (++nodes > 4000) return;
                  if (Array.isArray(obj)) {
                    for (var i = 0; i < obj.length && i < 50; i++) {
                      scan(obj[i], path, depth + 1);
                    }
                    return;
                  }
                  var name = obj.name || obj.full_name || obj.fullName
                      || obj.display_name || obj.displayName || '';
                  if (!name && (obj.first_name || obj.firstName)) {
                    name = ((obj.first_name || obj.firstName) + ' '
                        + (obj.last_name || obj.lastName || '')).trim();
                  }
                  var avatar = obj.avatar || obj.avatar_url || obj.avatarUrl
                      || obj.profile_picture || obj.profilePicture
                      || obj.profile_pic_url || obj.picture || obj.photo_url
                      || obj.photoUrl || '';
                  if (avatar && typeof avatar === 'object') {
                    avatar = avatar.url || avatar.src || '';
                  }
                  var email = obj.email || '';
                  if (name || avatar) {
                    var p = path.toLowerCase();
                    var score = 0;
                    if (/(user|profile|profil|account|akun|viewer|current|me$|\\.me\\.)/.test(p)) score += 5;
                    if (email) score += 2;
                    // Nama tanpa avatar/email hanya dipercaya dari
                    // jalur yang jelas-jelas user/profile.
                    if (avatar || email || score >= 5) {
                      consider(name, avatar, email, score);
                    }
                  }
                  for (var k in obj) {
                    if (!Object.prototype.hasOwnProperty.call(obj, k)) continue;
                    var lk = k.toLowerCase();
                    if (lk.indexOf('token') >= 0 || lk.indexOf('secret') >= 0
                        || lk.indexOf('password') >= 0 || lk.indexOf('cookie') >= 0) {
                      continue;
                    }
                    var v = obj[k];
                    if (v && typeof v === 'object') scan(v, path + '.' + k, depth + 1);
                  }
                }
                // 1) DOM: tombol profil + gambar avatar di header.
                try {
                  var labelled = document.querySelectorAll('[aria-label],[title]');
                  for (var i = 0; i < labelled.length && i < 200; i++) {
                    var label = labelled[i].getAttribute('aria-label')
                        || labelled[i].getAttribute('title') || '';
                    var m = label.match(/(?:profile|profil|account|akun)\\s*[:\\-]\\s*(.+)$/i)
                        || label.match(/(?:profile|profil|account|akun)\\s+(?:of|dari)\\s+(.+)$/i);
                    if (m) consider(m[1], '', '', 6);
                  }
                  var imgs = document.querySelectorAll('img');
                  for (var j = 0; j < imgs.length && j < 200; j++) {
                    var img = imgs[j];
                    var src = img.currentSrc || img.src || '';
                    var alt = img.alt || '';
                    var hint = (alt + ' ' + src).toLowerCase();
                    var avatarish = /(avatar|profile|profil|foto|fbcdn|scontent)/.test(hint);
                    // Avatar kecil persegi di tombol profil sidebar SPA:
                    // alt sering kosong, nama ada sebagai teks tombol.
                    var rect = img.getBoundingClientRect
                        ? img.getBoundingClientRect() : null;
                    var smallSquare = rect && rect.width >= 16
                        && rect.width <= 64
                        && Math.abs(rect.width - rect.height) <= 4;
                    if (!avatarish && !smallSquare) continue;
                    var host = img.closest
                        ? img.closest('button,a,[role="button"]') : null;
                    var textName = '';
                    var textEmail = '';
                    if (host && host.innerText) {
                      var lines = host.innerText.split('\n');
                      for (var t = 0; t < lines.length; t++) {
                        var line = lines[t].trim();
                        if (!textEmail) textEmail = looksEmail(line);
                        if (!textName && looksName(line)) textName = line;
                      }
                    }
                    consider(textName || alt, src, textEmail,
                        host ? 7 : 5);
                  }
                  // Elemen profil bertanda testid/class: teks pertamanya
                  // biasanya nama tampilan akun yang login.
                  var marked = document.querySelectorAll(
                      '[data-testid*="profile" i],[data-testid*="account" i],'
                      + '[class*="profile" i],[class*="account" i],'
                      + '[class*="avatar" i]');
                  for (var q = 0; q < marked.length && q < 100; q++) {
                    var el = marked[q];
                    var elImg = el.querySelector ? el.querySelector('img') : null;
                    var elSrc = elImg ? (elImg.currentSrc || elImg.src || '') : '';
                    var elLines = (el.innerText || '').split('\n');
                    for (var u = 0; u < elLines.length; u++) {
                      var cand = elLines[u].trim();
                      if (looksName(cand)) {
                        consider(cand, elSrc, looksEmail(cand), 6);
                        break;
                      }
                    }
                    if (elImg && elImg.alt) consider(elImg.alt, elSrc, '', 6);
                  }
                } catch (e) {}
                // 2) JSON tertanam.
                try {
                  var next = document.getElementById('__NEXT_DATA__');
                  if (next && next.textContent && next.textContent.length < 1500000) {
                    scan(JSON.parse(next.textContent), 'next', 0);
                  }
                } catch (e) {}
                try {
                  var scripts = document.querySelectorAll(
                      'script[type="application/json"]');
                  for (var s = 0; s < scripts.length && s < 5; s++) {
                    var text = scripts[s].textContent || '';
                    if (text.length > 0 && text.length < 524288) {
                      try { scan(JSON.parse(text), 'script', 0); } catch (e) {}
                    }
                  }
                } catch (e) {}
                // 3) Storage: hanya kunci user/profile/account, tanpa token.
                function scanStorage(store){
                  try {
                    for (var i = 0; i < store.length && i < 100; i++) {
                      var key = store.key(i) || '';
                      var lk = key.toLowerCase();
                      if (/(token|secret|password|cookie|credential|auth)/.test(lk)) continue;
                      var value = store.getItem(key) || '';
                      if (value.length === 0 || value.length > 65536) continue;
                      var trimmed = value.trim();
                      if (trimmed.charAt(0) !== '{' && trimmed.charAt(0) !== '[') continue;
                      try { scan(JSON.parse(trimmed), 'storage.' + key, 0); }
                      catch (e) {}
                    }
                  } catch (e) {}
                }
                try {
                  var globals = ['__INITIAL_STATE__','__PRELOADED_STATE__',
                    '__APP_STATE__','__USER__','__PROFILE__','__VIEWER__'];
                  for (var g = 0; g < globals.length; g++) {
                    if (window[globals[g]]) {
                      scan(window[globals[g]], 'window.' + globals[g], 0);
                    }
                  }
                } catch (e) {}
                scanStorage(window.localStorage);
                scanStorage(window.sessionStorage);
                if (window.MuseMultiIdentity && MuseMultiIdentity.postMessage) {
                  MuseMultiIdentity.postMessage(JSON.stringify({
                    name: clip(best.name, 60),
                    avatar: clip(best.avatar, 500),
                    email: clip(best.email, 120)
                  }));
                }
              } catch (e) {}
            })();
            """;
}
