import UIKit
import WebKit
import Network

// MuseHub iOS — samakan APK Android: bar atas biru langit, sidebar akun
// overlay + pencarian, dock bawah 5 ikon, menu tekan-lama per akun.
// Sesi per akun: WKWebsiteDataStore(forIdentifier:) iOS 17+.

struct Account: Codable, Identifiable {
    var id: UUID = UUID()
    var name: String = ""
    var note: String = ""
    var tag: String = ""
    var pinned: Bool = false
    var proxy: String = ""          // "" = langsung; "host:port" / "socks5://host:port"
    var desktopMode: Bool = false
    var zoomPercent: Int = 100
    var detectedName: String = ""
    var detectedAvatarUrl: String = ""
    var manualName: Bool = false
    var displayName: String {
        if manualName && !name.trimmingCharacters(in: .whitespaces).isEmpty { return name }
        if !detectedName.isEmpty { return detectedName }
        return name
    }
}

final class Store {
    static let shared = Store()
    var accounts: [Account] = []
    var darkTheme = false
    var currentId: UUID?
    private let key = "musehub.v1"
    func load() {
        guard let d = UserDefaults.standard.data(forKey: key),
              let obj = try? JSONDecoder().decode([String: Data].self, from: d) else { return }
        if let a = obj["accounts"] { accounts = (try? JSONDecoder().decode([Account].self, from: a)) ?? [] }
        darkTheme = obj["dark"] != nil
        if let c = obj["current"], let s = String(data: c, encoding: .utf8) { currentId = UUID(uuidString: s) }
    }
    func save() {
        var obj: [String: Data] = ["accounts": (try? JSONEncoder().encode(accounts)) ?? Data()]
        if darkTheme { obj["dark"] = Data([1]) }
        if let c = currentId { obj["current"] = Data(c.uuidString.utf8) }
        UserDefaults.standard.set(try? JSONEncoder().encode(obj), forKey: key)
    }
}

func hex(_ v: UInt32) -> UIColor {
    UIColor(red: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255,
            blue: CGFloat(v & 0xff) / 255, alpha: 1)
}

struct Palette {
    let bg, surface, text, muted, accent, chip, sky, skySoft: UIColor
    init(dark: Bool) {
        if dark {
            bg = hex(0x121212); surface = hex(0x1E1E1E); text = hex(0xF2F2F2)
            muted = hex(0x9E9E9E); accent = hex(0x7C9EFF); chip = hex(0x2A2A2A)
            sky = hex(0x2E7CA6); skySoft = hex(0x1E4E66)
        } else {
            bg = hex(0xFFFFFF); surface = hex(0xF5F5F7); text = hex(0x16161A)
            muted = hex(0x6B6B70); accent = hex(0x2F5BFF); chip = hex(0xECECF1)
            sky = hex(0xA8DDF5); skySoft = hex(0xD6F0FC)
        }
    }
}

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    func application(_ app: UIApplication,
                     didFinishLaunchingWithOptions o: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        Store.shared.load()
        window = UIWindow(frame: UIScreen.main.bounds)
        window?.rootViewController = MainViewController()
        window?.makeKeyAndVisible()
        return true
    }
}

final class MainViewController: UIViewController, WKNavigationDelegate, UITableViewDataSource,
                                UITableViewDelegate, UISearchBarDelegate {
    private var pal: Palette { Palette(dark: Store.shared.darkTheme) }
    private var webView: WKWebView?
    private var current: Account? {
        get { Store.shared.accounts.first { $0.id == Store.shared.currentId } }
        set { Store.shared.currentId = newValue?.id }
    }
    private let topBar = UIView(), statusRow = UIView(), dock = UIView()
    private let activeLabel = UILabel(), statusLabel = UILabel()
    private let activeAvatar = UIImageView()
    private let progress = UIProgressView(progressViewStyle: .bar)
    private let sidebar = UIView(), scrim = UIView()
    private let table = UITableView()
    private let search = UISearchBar()
    private var sidebarOpen = false
    private var desktopButton: UIButton?
    private var themeButton: UIButton?
    private var filtered: [Account] {
        let q = (search.text ?? "").lowercased()
        let sorted = Store.shared.accounts.sorted { ($0.pinned ? 0 : 1) < ($1.pinned ? 0 : 1) }
        return q.isEmpty ? sorted : sorted.filter {
            $0.displayName.lowercased().contains(q) || $0.tag.lowercased().contains(q)
                || $0.note.lowercased().contains(q)
        }
    }
    private let homeURL = URL(string: "https://muse.ai")!
    private let desktopUA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"

    override func viewDidLoad() {
        super.viewDidLoad()
        if Store.shared.accounts.isEmpty {
            Store.shared.accounts = [Account(name: "Akun 1")]
            Store.shared.currentId = Store.shared.accounts[0].id
            Store.shared.save()
        }
        buildUI()
        if let c = current ?? Store.shared.accounts.first { open(c) }
    }

    private func label(_ s: String, _ size: CGFloat, bold: Bool = false) -> UILabel {
        let l = UILabel(); l.text = s
        l.font = bold ? .boldSystemFont(ofSize: size) : .systemFont(ofSize: size)
        l.textColor = pal.text; l.numberOfLines = 1
        return l
    }
    private func iconBtn(_ symbol: String, _ desc: String, _ action: Selector) -> UIButton {
        let b = UIButton(type: .system)
        b.setImage(UIImage(systemName: symbol), for: .normal)
        b.tintColor = pal.text
        b.accessibilityLabel = desc
        b.addTarget(self, action: action, for: .touchUpInside)
        return b
    }
    private func chipBtn(_ title: String, _ action: Selector) -> UIButton {
        let b = UIButton(type: .system)
        b.setTitle(title, for: .normal)
        b.setTitleColor(pal.text, for: .normal)
        b.backgroundColor = pal.chip
        b.layer.cornerRadius = 18
        b.titleLabel?.font = .systemFont(ofSize: 14)
        b.addTarget(self, action: action, for: .touchUpInside)
        return b
    }
    private func pin(_ v: UIView, _ edges: [(NSLayoutConstraint.Attribute, UIView, NSLayoutConstraint.Attribute, CGFloat)]) {
        v.translatesAutoresizingMaskIntoConstraints = false
        for (a, other, b, c) in edges {
            v.leadingAnchor.constraint(equalTo: other.leadingAnchor, constant: c).isActive = a == .leading
            if a == .trailing { v.trailingAnchor.constraint(equalTo: other.trailingAnchor, constant: c).isActive = true }
            if a == .top { v.topAnchor.constraint(equalTo: other.topAnchor, constant: c).isActive = true }
            if a == .bottom { v.bottomAnchor.constraint(equalTo: other.bottomAnchor, constant: c).isActive = true }
            _ = b
        }
    }

    private func buildUI() {
        view.backgroundColor = pal.bg
        // Bar atas biru langit: ☰ MuseHub avatar+nama aktif, ikon tema.
        topBar.backgroundColor = pal.sky
        view.addSubview(topBar)
        topBar.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            topBar.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            topBar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            topBar.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            topBar.heightAnchor.constraint(equalToConstant: 52)])
        let burger = chipBtn("☰", #selector(toggleSidebar))
        burger.accessibilityLabel = "Buka daftar akun"
        let title = label("MuseHub", 16, bold: true)
        activeAvatar.layer.cornerRadius = 15; activeAvatar.clipsToBounds = true
        activeAvatar.backgroundColor = pal.chip
        activeLabel.font = .systemFont(ofSize: 13); activeLabel.textColor = pal.text
        themeButton = iconBtn(Store.shared.darkTheme ? "sun.max" : "moon",
                              Store.shared.darkTheme ? "Tema terang" : "Tema gelap",
                              #selector(toggleTheme))
        let topStack = UIStackView(arrangedSubviews: [burger, title, activeAvatar, activeLabel, themeButton!])
        topStack.axis = .horizontal; topStack.alignment = .center; topStack.spacing = 6
        topBar.addSubview(topStack)
        topStack.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            topStack.leadingAnchor.constraint(equalTo: topBar.leadingAnchor, constant: 6),
            topStack.trailingAnchor.constraint(equalTo: topBar.trailingAnchor, constant: -6),
            topStack.centerYAnchor.constraint(equalTo: topBar.centerYAnchor),
            burger.widthAnchor.constraint(equalToConstant: 44),
            burger.heightAnchor.constraint(equalToConstant: 38),
            activeAvatar.widthAnchor.constraint(equalToConstant: 30),
            activeAvatar.heightAnchor.constraint(equalToConstant: 30),
            themeButton!.widthAnchor.constraint(equalToConstant: 48),
            themeButton!.heightAnchor.constraint(equalToConstant: 48)])
        progress.progressTintColor = pal.accent
        view.addSubview(progress)
        progress.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            progress.topAnchor.constraint(equalTo: topBar.bottomAnchor),
            progress.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            progress.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            progress.heightAnchor.constraint(equalToConstant: 3)])
        // Baris status proxy di atas dock.
        statusRow.backgroundColor = pal.skySoft
        statusLabel.font = .systemFont(ofSize: 11); statusLabel.textColor = pal.muted
        statusRow.addSubview(statusLabel)
        statusLabel.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            statusLabel.leadingAnchor.constraint(equalTo: statusRow.leadingAnchor, constant: 12),
            statusLabel.trailingAnchor.constraint(equalTo: statusRow.trailingAnchor, constant: -6),
            statusLabel.centerYAnchor.constraint(equalTo: statusRow.centerYAnchor)])
        // Dock bawah 5 ikon: beranda, muat ulang, zoom-, zoom+, desktop/HP.
        dock.backgroundColor = pal.sky
        desktopButton = iconBtn("desktopcomputer", "Mode desktop", #selector(toggleDesktop))
        let dockStack = UIStackView(arrangedSubviews: [
            iconBtn("house", "Beranda", #selector(goHome)),
            iconBtn("arrow.clockwise", "Muat ulang", #selector(reloadPage)),
            iconBtn("minus.magnifyingglass", "Perkecil zoom", #selector(zoomOut)),
            iconBtn("plus.magnifyingglass", "Perbesar zoom", #selector(zoomIn)),
            desktopButton!])
        dockStack.axis = .horizontal; dockStack.distribution = .fillEqually
        dock.addSubview(dockStack)
        dockStack.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            dockStack.leadingAnchor.constraint(equalTo: dock.leadingAnchor, constant: 6),
            dockStack.trailingAnchor.constraint(equalTo: dock.trailingAnchor, constant: -6),
            dockStack.topAnchor.constraint(equalTo: dock.topAnchor),
            dockStack.bottomAnchor.constraint(equalTo: dock.bottomAnchor)])
        view.addSubview(statusRow); view.addSubview(dock)
        statusRow.translatesAutoresizingMaskIntoConstraints = false
        dock.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            dock.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            dock.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            dock.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
            dock.heightAnchor.constraint(equalToConstant: 54),
            statusRow.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            statusRow.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            statusRow.bottomAnchor.constraint(equalTo: dock.topAnchor),
            statusRow.heightAnchor.constraint(equalToConstant: 24)])
        buildSidebar()
        refreshHeader()
    }

    private func buildSidebar() {
        scrim.backgroundColor = UIColor.black.withAlphaComponent(0.4)
        scrim.isHidden = true
        scrim.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(toggleSidebar)))
        view.addSubview(scrim)
        scrim.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            scrim.topAnchor.constraint(equalTo: view.topAnchor),
            scrim.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            scrim.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            scrim.bottomAnchor.constraint(equalTo: view.bottomAnchor)])
        sidebar.backgroundColor = pal.surface
        sidebar.layer.shadowOpacity = 0.25; sidebar.layer.shadowRadius = 8
        sidebar.isHidden = true
        view.addSubview(sidebar)
        sidebar.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            sidebar.topAnchor.constraint(equalTo: view.topAnchor),
            sidebar.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            sidebar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            sidebar.widthAnchor.constraint(equalToConstant: min(276, view.bounds.width * 0.85))])
        let heading = label("Akun", 17, bold: true)
        let close = chipBtn("✕", #selector(toggleSidebar))
        close.accessibilityLabel = "Tutup daftar akun"
        let headStack = UIStackView(arrangedSubviews: [heading, close])
        headStack.axis = .horizontal; headStack.alignment = .center
        search.placeholder = "Cari akun…"; search.delegate = self
        search.searchBarStyle = .minimal
        table.dataSource = self; table.delegate = self
        table.backgroundColor = pal.surface
        table.register(UITableViewCell.self, forCellReuseIdentifier: "acct")
        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(rowLongPress(_:)))
        table.addGestureRecognizer(longPress)
        let add = chipBtn("+ Akun", #selector(addAccount))
        let menu = chipBtn("☰  Menu", #selector(showMainMenu))
        let stack = UIStackView(arrangedSubviews: [headStack, search, table, add, menu])
        stack.axis = .vertical; stack.spacing = 6
        sidebar.addSubview(stack)
        stack.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: sidebar.safeAreaLayoutGuide.topAnchor, constant: 10),
            stack.leadingAnchor.constraint(equalTo: sidebar.leadingAnchor, constant: 10),
            stack.trailingAnchor.constraint(equalTo: sidebar.trailingAnchor, constant: -10),
            stack.bottomAnchor.constraint(equalTo: sidebar.safeAreaLayoutGuide.bottomAnchor, constant: -10),
            add.heightAnchor.constraint(equalToConstant: 42),
            menu.heightAnchor.constraint(equalToConstant: 44)])
    }

    // MARK: WebView per akun
    private func open(_ account: Account) {
        current = account; Store.shared.save()
        webView?.removeFromSuperview()
        let config = WKWebViewConfiguration()
        let store = WKWebsiteDataStore(forIdentifier: account.id)
        applyProxy(account.proxy, to: store)
        config.websiteDataStore = store
        config.allowsInlineMediaPlayback = true
        let wv = WKWebView(frame: .zero, configuration: config)
        wv.navigationDelegate = self
        wv.allowsBackForwardNavigationGestures = true
        if account.desktopMode { wv.customUserAgent = desktopUA }
        wv.pageZoom = CGFloat(account.zoomPercent) / 100
        view.insertSubview(wv, belowSubview: statusRow)
        wv.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            wv.topAnchor.constraint(equalTo: progress.bottomAnchor),
            wv.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            wv.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            wv.bottomAnchor.constraint(equalTo: statusRow.topAnchor)])
        webView = wv
        wv.addObserver(self, forKeyPath: "estimatedProgress", options: .new, context: nil)
        wv.load(URLRequest(url: homeURL))
        refreshHeader(); table.reloadData()
    }

    private func applyProxy(_ raw: String, to store: WKWebsiteDataStore) {
        // iOS 17+: proxyConfigurations per data store. Format: host:port
        // (HTTP CONNECT) atau socks5://host:port. Proxy berpassword dan
        // protokol xray (vless/vmess/trojan) TIDAK didukung API iOS.
        let s = raw.trimmingCharacters(in: .whitespaces)
        guard !s.isEmpty else { store.proxyConfigurations = []; return }
        let socks = s.hasPrefix("socks5://")
        let body = socks ? String(s.dropFirst(9)) : s.replacingOccurrences(of: "http://", with: "")
        let parts = body.split(separator: ":")
        guard parts.count == 2, let port = UInt16(parts[1]),
              let nwPort = NWEndpoint.Port(rawValue: port) else {
            statusLabel.text = "Proxy tidak valid: \(s)"; return
        }
        let endpoint = NWEndpoint.hostPort(host: NWEndpoint.Host(String(parts[0])), port: nwPort)
        store.proxyConfigurations = [socks ? ProxyConfiguration(socksv5Proxy: endpoint)
                                           : ProxyConfiguration(httpCONNECTProxy: endpoint)]
    }

    override func observeValue(forKeyPath keyPath: String?, of object: Any?,
                               change: [NSKeyValueChangeKey: Any]?, context: UnsafeMutableRawPointer?) {
        if keyPath == "estimatedProgress", let wv = webView {
            progress.progress = Float(wv.estimatedProgress)
            progress.isHidden = wv.estimatedProgress >= 1
        }
    }

    func webView(_ wv: WKWebView, didFinish navigation: WKNavigation!) {
        detectIdentity(wv)
    }

    private func detectIdentity(_ wv: WKWebView) {
        // Sama strategi APK: nama/avatar dari DOM profil + JSON tertanam.
        // Token/cookie/password tidak pernah dibaca.
        let js = """
        (function(){var name='',avatar='';
        document.querySelectorAll('[aria-label],[title]').forEach(function(e){
          var l=e.getAttribute('aria-label')||e.getAttribute('title')||'';
          var m=l.match(/(?:profile|profil|account|akun)\\s*[:\\-]\\s*(.+)$/i);
          if(m&&!name)name=m[1].trim().slice(0,60);});
        document.querySelectorAll('img').forEach(function(i){
          var s=i.src||'';if(!avatar&&s.indexOf('https://')===0&&/avatar|profile/i.test(s+(i.alt||'')))avatar=s.slice(0,500);});
        return name+'\\u0001'+avatar;})()
        """
        wv.evaluateJavaScript(js) { [weak self] result, _ in
            guard let self, let s = result as? String else { return }
            let parts = s.split(separator: "\u{1}", omittingEmptySubsequences: false)
            guard var acct = self.current else { return }
            var changed = false
            if parts.count > 0, !parts[0].isEmpty, acct.detectedName != String(parts[0]) {
                acct.detectedName = String(parts[0]); changed = true
            }
            if parts.count > 1, !parts[1].isEmpty, acct.detectedAvatarUrl != String(parts[1]) {
                acct.detectedAvatarUrl = String(parts[1]); changed = true
            }
            if changed {
                if let i = Store.shared.accounts.firstIndex(where: { $0.id == acct.id }) {
                    Store.shared.accounts[i] = acct
                }
                Store.shared.save(); self.refreshHeader(); self.table.reloadData()
            }
        }
    }

    private func refreshHeader() {
        guard let c = current else { return }
        activeLabel.text = c.displayName
        statusLabel.text = c.proxy.isEmpty ? "Proxy: langsung" : "Proxy: \(c.proxy)"
        desktopButton?.setImage(UIImage(systemName: c.desktopMode ? "iphone" : "desktopcomputer"),
                                for: .normal)
        desktopButton?.tintColor = c.desktopMode ? pal.accent : pal.text
        desktopButton?.accessibilityLabel = c.desktopMode ? "Mode HP" : "Mode desktop"
        if let url = URL(string: c.detectedAvatarUrl), !c.detectedAvatarUrl.isEmpty {
            URLSession.shared.dataTask(with: url) { [weak self] data, _, _ in
                guard let data, let img = UIImage(data: data) else { return }
                DispatchQueue.main.async { self?.activeAvatar.image = img }
            }.resume()
        } else { activeAvatar.image = nil }
    }

    // MARK: Aksi dock/bar
    @objc private func toggleSidebar() {
        sidebarOpen.toggle()
        sidebar.isHidden = !sidebarOpen; scrim.isHidden = !sidebarOpen
        if sidebarOpen { view.bringSubviewToFront(scrim); view.bringSubviewToFront(sidebar); table.reloadData() }
    }
    @objc private func toggleTheme() {
        Store.shared.darkTheme.toggle(); Store.shared.save()
        // Sama APK: UI dibuat ulang saat tema berganti.
        view.subviews.forEach { $0.removeFromSuperview() }
        if let c = current { buildUI(); open(c) }
    }
    @objc private func goHome() { webView?.load(URLRequest(url: homeURL)) }
    @objc private func reloadPage() { webView?.reload() }
    @objc private func zoomOut() { adjustZoom(-10) }
    @objc private func zoomIn() { adjustZoom(10) }
    private func adjustZoom(_ delta: Int) {
        guard var c = current else { return }
        c.zoomPercent = max(50, min(200, c.zoomPercent + delta))
        update(c); webView?.pageZoom = CGFloat(c.zoomPercent) / 100
    }
    @objc private func toggleDesktop() {
        guard var c = current else { return }
        c.desktopMode.toggle(); update(c); open(c)
        toast(c.desktopMode ? "Mode desktop aktif untuk akun ini" : "Mode ponsel aktif untuk akun ini")
    }
    private func update(_ account: Account) {
        if let i = Store.shared.accounts.firstIndex(where: { $0.id == account.id }) {
            Store.shared.accounts[i] = account
        }
        Store.shared.save(); refreshHeader()
    }
    private func toast(_ msg: String) {
        let a = UIAlertController(title: nil, message: msg, preferredStyle: .alert)
        present(a, animated: true)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { a.dismiss(animated: true) }
    }
    private func prompt(_ title: String, _ message: String?, initial: String = "",
                        placeholder: String = "", done: @escaping (String) -> Void) {
        let a = UIAlertController(title: title, message: message, preferredStyle: .alert)
        a.addTextField { $0.text = initial; $0.placeholder = placeholder }
        a.addAction(UIAlertAction(title: "Batal", style: .cancel))
        a.addAction(UIAlertAction(title: "Simpan", style: .default) { _ in
            done(a.textFields?.first?.text ?? "")
        })
        present(a, animated: true)
    }

    // MARK: Sidebar / akun
    func searchBar(_ sb: UISearchBar, textDidChange text: String) { table.reloadData() }
    func tableView(_ tv: UITableView, numberOfRowsInSection s: Int) -> Int { filtered.count }
    func tableView(_ tv: UITableView, cellForRowAt ip: IndexPath) -> UITableViewCell {
        let cell = tv.dequeueReusableCell(withIdentifier: "acct", for: ip)
        let a = filtered[ip.row]
        var cfg = cell.defaultContentConfiguration()
        cfg.text = (a.pinned ? "📌 " : "") + a.displayName
        let sub = [a.tag, a.note].filter { !$0.isEmpty }.joined(separator: " · ")
        cfg.secondaryText = sub.isEmpty ? nil : sub
        cfg.textProperties.color = pal.text
        cfg.secondaryTextProperties.color = pal.muted
        cell.contentConfiguration = cfg
        cell.backgroundColor = a.id == current?.id ? pal.skySoft : pal.surface
        cell.layer.cornerRadius = 14
        return cell
    }
    func tableView(_ tv: UITableView, didSelectRowAt ip: IndexPath) {
        open(filtered[ip.row]); toggleSidebar()
    }
    @objc private func rowLongPress(_ g: UILongPressGestureRecognizer) {
        guard g.state == .began,
              let ip = table.indexPathForRow(at: g.location(in: table)) else { return }
        showAccountMenu(filtered[ip.row])
    }
    @objc private func addAccount() {
        prompt("Tambah akun", nil, placeholder: "Nama akun") { [weak self] name in
            guard let self else { return }
            var a = Account(name: name.isEmpty ? "Akun \(Store.shared.accounts.count + 1)" : name)
            a.manualName = !name.isEmpty
            Store.shared.accounts.append(a); Store.shared.save()
            self.table.reloadData(); self.open(a); self.toggleSidebar()
        }
    }
    private func showAccountMenu(_ account: Account) {
        // Urutan & label sama persis menu tekan-lama APK.
        let sheet = UIAlertController(title: account.displayName, message: nil,
                                      preferredStyle: .actionSheet)
        func add(_ title: String, _ style: UIAlertAction.Style = .default,
                 _ fn: @escaping () -> Void) {
            sheet.addAction(UIAlertAction(title: title, style: style) { _ in fn() })
        }
        add("Buka akun") { [weak self] in self?.open(account); self?.toggleSidebar() }
        add(account.pinned ? "Lepas pin" : "Pin akun") { [weak self] in
            var a = account; a.pinned.toggle(); self?.update(a); self?.table.reloadData() }
        add("Ganti nama") { [weak self] in
            self?.prompt("Ganti nama akun",
                         "Nama manual tidak ditimpa deteksi nama Muse. Kosongkan = nama Muse otomatis.",
                         initial: account.manualName ? account.name : "",
                         placeholder: "Nama akun") { name in
                var a = account; a.name = name; a.manualName = !name.isEmpty
                self?.update(a); self?.table.reloadData()
            } }
        add("Catatan & tag") { [weak self] in
            let a2 = UIAlertController(title: "Catatan & tag — \(account.displayName)",
                                       message: nil, preferredStyle: .alert)
            a2.addTextField { $0.text = account.note; $0.placeholder = "Catatan bebas" }
            a2.addTextField { $0.text = account.tag; $0.placeholder = "Tag" }
            a2.addAction(UIAlertAction(title: "Batal", style: .cancel))
            a2.addAction(UIAlertAction(title: "Simpan", style: .default) { _ in
                var a = account
                a.note = a2.textFields?[0].text ?? ""; a.tag = a2.textFields?[1].text ?? ""
                self?.update(a); self?.table.reloadData()
            })
            self?.present(a2, animated: true) }
        add("Proxy untuk akun ini") { [weak self] in
            self?.prompt("Proxy untuk akun ini",
                         "Kosong = langsung. Format host:port (HTTP) atau socks5://host:port. Proxy berpassword & protokol xray tidak didukung iOS.",
                         initial: account.proxy, placeholder: "host:port") { value in
                var a = account; a.proxy = value; self?.update(a)
                if a.id == self?.current?.id { self?.open(a) }
            } }
        add(account.desktopMode ? "Matikan mode desktop" : "Nyalakan mode desktop") { [weak self] in
            var a = account; a.desktopMode.toggle(); self?.update(a)
            if a.id == self?.current?.id { self?.open(a) } }
        add("Geser ke atas") { [weak self] in self?.move(account, -1) }
        add("Geser ke bawah") { [weak self] in self?.move(account, 1) }
        add("Paling atas") { [weak self] in self?.moveEdge(account, true) }
        add("Paling bawah") { [weak self] in self?.moveEdge(account, false) }
        add("Buat shortcut di layar utama") { [weak self] in
            // iOS tidak mengizinkan aplikasi membuat shortcut layar utama
            // per akun seperti Android; jujur, bukan diam-diam dihilangkan.
            self?.toast("iOS tidak mendukung shortcut per akun dari dalam aplikasi") }
        add("Hapus akun", .destructive) { [weak self] in
            let a2 = UIAlertController(title: "Hapus akun \"\(account.displayName)\"?",
                                       message: "Sesi login akun ini ikut terhapus.",
                                       preferredStyle: .alert)
            a2.addAction(UIAlertAction(title: "Batal", style: .cancel))
            a2.addAction(UIAlertAction(title: "Hapus", style: .destructive) { _ in
                WKWebsiteDataStore.remove(forIdentifier: account.id) { _ in }
                Store.shared.accounts.removeAll { $0.id == account.id }
                if Store.shared.accounts.isEmpty {
                    Store.shared.accounts = [Account(name: "Akun 1")]
                }
                Store.shared.save(); self?.table.reloadData()
                if let first = Store.shared.accounts.first { self?.open(first) }
            })
            self?.present(a2, animated: true) }
        sheet.addAction(UIAlertAction(title: "Batal", style: .cancel))
        if let pop = sheet.popoverPresentationController {
            pop.sourceView = table; pop.sourceRect = table.bounds
        }
        present(sheet, animated: true)
    }
    private func move(_ account: Account, _ delta: Int) {
        guard let i = Store.shared.accounts.firstIndex(where: { $0.id == account.id }) else { return }
        let j = i + delta
        guard j >= 0 && j < Store.shared.accounts.count else { return }
        Store.shared.accounts.swapAt(i, j); Store.shared.save(); table.reloadData()
    }
    private func moveEdge(_ account: Account, _ top: Bool) {
        guard let i = Store.shared.accounts.firstIndex(where: { $0.id == account.id }) else { return }
        let a = Store.shared.accounts.remove(at: i)
        if top { Store.shared.accounts.insert(a, at: 0) } else { Store.shared.accounts.append(a) }
        Store.shared.save(); table.reloadData()
    }
    @objc private func showMainMenu() {
        toggleSidebar()
        let sheet = UIAlertController(title: "Menu", message: nil, preferredStyle: .actionSheet)
        sheet.addAction(UIAlertAction(title: "Tentang aplikasi", style: .default) { [weak self] _ in
            self?.toast("MuseHub iOS — pengelola banyak akun Muse, sesi & proxy per akun") })
        sheet.addAction(UIAlertAction(title: "Batal", style: .cancel))
        if let pop = sheet.popoverPresentationController {
            pop.sourceView = view; pop.sourceRect = view.bounds
        }
        present(sheet, animated: true)
    }
}
