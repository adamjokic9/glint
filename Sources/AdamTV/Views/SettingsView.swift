import SwiftUI
import AppKit

/// Settings tab: everything you'd find in the settings of TiviMate / IPTV Smarters, in AdamTV's style.
struct SettingsView: View {
    let api: XtreamAPI
    @ObservedObject var live: LiveStore
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var session: Session
    @EnvironmentObject var library: Library
    @AppStorage("settingsPane") private var pane = "playlists"

    private let panes: [CategorySidebar.Item] = [
        .init(id: "playlists", name: "Playlists", icon: "list.bullet.rectangle"),
        .init(id: "general", name: "General", icon: "gearshape"),
        .init(id: "appearance", name: "Appearance", icon: "paintpalette"),
        .init(id: "live", name: "Live TV", icon: "dot.radiowaves.left.and.right"),
        .init(id: "groups", name: "Groups", icon: "square.stack.3d.up"),
        .init(id: "vod", name: "Movies & Series", icon: "film.stack"),
        .init(id: "guide", name: "TV Guide", icon: "calendar.day.timeline.left"),
        .init(id: "sports", name: "Sports", icon: "sportscourt"),
        .init(id: "player", name: "Player", icon: "play.rectangle"),
        .init(id: "parental", name: "Parental Control", icon: "lock.shield"),
        .init(id: "storage", name: "Storage", icon: "internaldrive"),
        .init(id: "about", name: "About", icon: "info.circle"),
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Settings").font(.system(size: 30, weight: .heavy)).tracking(-0.5).frame(height: 50)
            HStack(alignment: .top, spacing: 16) {
                CategorySidebar(items: panes, selected: $pane).frame(width: 210)
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        switch pane {
                        case "playlists": PlaylistsPane(live: live)
                        case "general": GeneralPane()
                        case "appearance": AppearancePane()
                        case "live": LivePane()
                        case "groups": GroupsPane(api: api, live: live)
                        case "vod": VODPane()
                        case "guide": GuidePane(live: live)
                        case "sports": SportsPane()
                        case "player": PlayerPane()
                        case "parental": ParentalPane()
                        case "storage": StoragePane(live: live)
                        default: AboutPane()
                        }
                    }
                    .frame(maxWidth: 760, alignment: .leading)
                    .padding(.bottom, 30)
                }
                .scrollIndicators(.never)
            }
        }
        .padding(.horizontal, 20).padding(.top, 32).padding(.bottom, 16)
    }
}

// MARK: - Building blocks

struct SettingsCard<Content: View>: View {
    let title: String
    var footer: String? = nil
    @ViewBuilder var content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title.uppercased()).font(.system(size: 11, weight: .heavy)).tracking(0.6).foregroundStyle(Theme.label)
                .padding(.leading, 4)
            VStack(spacing: 0) { content() }
                .card(radius: 16)
            if let footer {
                Text(footer).font(.caption).foregroundStyle(Theme.textDim).padding(.horizontal, 4)
            }
        }
    }
}

struct SettingRow<Control: View>: View {
    let title: String
    var detail: String? = nil
    var last = false
    @ViewBuilder var control: () -> Control

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.system(size: 13.5, weight: .medium))
                    if let detail { Text(detail).font(.caption).foregroundStyle(Theme.textDim) }
                }
                Spacer(minLength: 12)
                control()
            }
            .padding(.horizontal, 16).padding(.vertical, 12)
            if !last { Divider().overlay(Theme.stroke).padding(.leading, 16) }
        }
    }
}

let refreshIntervals: [(Int, String)] = [
    (0, "Never"), (30, "Every 30 minutes"), (60, "Every hour"), (120, "Every 2 hours"), (180, "Every 3 hours"),
    (360, "Every 6 hours"), (720, "Every 12 hours"), (1440, "Every day"),
]

private let relative: RelativeDateTimeFormatter = { let f = RelativeDateTimeFormatter(); f.unitsStyle = .full; return f }()

func lastUpdated(_ date: Date?) -> String {
    guard let date else { return "Not updated yet" }
    if Date().timeIntervalSince(date) < 60 { return "Last updated just now" }
    return "Last updated " + relative.localizedString(for: date, relativeTo: Date())
}

private func menu<T: Hashable>(_ sel: Binding<T>, _ options: [(T, String)]) -> some View {
    Picker("", selection: sel) {
        ForEach(options, id: \.0) { Text($0.1).tag($0.0) }
    }
    .labelsHidden().pickerStyle(.menu).fixedSize()
}

// MARK: - Playlists

private struct PlaylistsPane: View {
    @ObservedObject var live: LiveStore
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var session: Session
    @State private var renaming: String?
    @State private var newName = ""

    var body: some View {
        SettingsCard(title: "Playlists", footer: "Each playlist is an Xtream Codes login. Logins are kept in your Mac's Keychain.") {
            ForEach(Array(session.accounts.enumerated()), id: \.element.id) { i, acc in
                SettingRow(title: acc.name, detail: "\(acc.credentials.username) · \(URL(string: acc.credentials.server)?.host ?? acc.credentials.server)",
                           last: i == session.accounts.count - 1) {
                    HStack(spacing: 10) {
                        if renaming == acc.id {
                            TextField("Name", text: $newName).textFieldStyle(.roundedBorder).frame(width: 160)
                                .onSubmit { session.rename(acc.id, to: newName); renaming = nil }
                        }
                        if acc.id == session.activeId {
                            Text("Active").font(.caption.weight(.bold))
                                .padding(.horizontal, 8).padding(.vertical, 3)
                                .background(Theme.gradient, in: Capsule())
                        } else {
                            Button("Switch") { session.switchTo(acc.id) }
                        }
                        Menu {
                            Button("Rename") { newName = acc.name; renaming = acc.id }
                            Button("Remove", role: .destructive) { session.remove(acc.id) }
                        } label: { Image(systemName: "ellipsis.circle") }
                        .menuStyle(.borderlessButton).fixedSize()
                    }
                }
            }
        }
        Button { session.addingAccount = true } label: {
            Label("Add playlist", systemImage: "plus").padding(.horizontal, 14).frame(height: 36)
                .background(Theme.gradient, in: RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)

        SettingsCard(title: "Updating") {
            SettingRow(title: "Update playlist on startup", detail: "Off opens instantly from the last saved lists.") {
                Toggle("", isOn: $settings.refreshOnStart).labelsHidden().toggleStyle(.switch)
            }
            SettingRow(title: "Update playlist automatically", detail: "Channels, groups, movies and series, while the app is open.") {
                menu($settings.playlistRefreshMinutes, refreshIntervals)
            }
            SettingRow(title: "Update playlist now", detail: lastUpdated(settings.lastPlaylistUpdate)) {
                Button(live.playlistUpdating ? "Updating…" : "Update") { Task { await live.updatePlaylist() } }
                    .disabled(live.playlistUpdating)
            }
            SettingRow(title: "Update TV Guide automatically", detail: "The guide always updates when the app starts, then on this schedule while it's open.") {
                menu($settings.epgRefreshMinutes, refreshIntervals)
            }
            SettingRow(title: "Update TV Guide now", detail: lastUpdated(settings.lastEPGUpdate), last: true) {
                Button(live.epgUpdating ? "Updating…" : "Update") { Task { await live.refreshEPG() } }
                    .disabled(live.epgUpdating)
            }
        }
    }
}

// MARK: - General

private struct GeneralPane: View {
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        SettingsCard(title: "Startup") {
            SettingRow(title: "Open on") {
                menu($settings.startupScreen, [("home", "Home"), ("live", "Live TV Guide"), ("movies", "Movies"), ("series", "Series"), ("sports", "Sports"), ("history", "History")])
            }
            SettingRow(title: "Play last channel on startup", last: true) {
                Toggle("", isOn: $settings.autoplayLast).labelsHidden().toggleStyle(.switch)
            }
        }
        SettingsCard(title: "Clock") {
            SettingRow(title: "Time format", last: true) {
                menu($settings.timeFormat, [("system", "System"), ("h12", "12-hour (9:30 PM)"), ("h24", "24-hour (21:30)")])
            }
        }
    }
}

// MARK: - Movies & Series

private struct VODPane: View {
    @EnvironmentObject var settings: AppSettings
    @ObservedObject private var trending = Trending.shared
    @State private var key = ""

    var body: some View {
        let region = Trending.regionName(settings.trendingRegion)
        SettingsCard(title: "Trending", footer: "Rows at the top of Movies and Series show what people in \(region) are watching right now (overall, on Netflix and on Prime Video), only titles your playlist has. The charts come from TMDB once a day. ATV has a key built in; you only need your own (themoviedb.org > Settings > API) if you want to use a different one.") {
            SettingRow(title: "Show Trending row") {
                Toggle("", isOn: $settings.showTrending).labelsHidden().toggleStyle(.switch)
            }
            SettingRow(title: "Country") {
                Picker("", selection: Binding(get: { settings.trendingRegion }, set: { settings.trendingRegion = $0; trending.reset() })) {
                    ForEach(Trending.regions, id: \.0) { Text($0.1).tag($0.0) }
                }
                .labelsHidden().pickerStyle(.menu).fixedSize()
            }
            SettingRow(title: "Top on Netflix row") { serviceToggle("netflix") }
            SettingRow(title: "Top on Prime Video row") { serviceToggle("prime") }
            SettingRow(title: "Your own TMDB key", detail: Trending.builtInKey.isEmpty ? "API key or read access token" : "Optional. Leave empty to use the built-in key") {
                TextField("Paste your key", text: $key)
                    .textFieldStyle(.roundedBorder).frame(width: 260)
                    .onSubmit { save() }
                    .onChange(of: key) { _, _ in save() }
            }
            SettingRow(title: "Refresh now", detail: trending.status.isEmpty ? "Otherwise it refreshes once a day" : trending.status, last: true) {
                Button("Refresh") {
                    Task { await trending.ensure("vod", force: true); await trending.ensure("series", force: true) }
                }
                .disabled(!Trending.hasKey)
            }
        }
        SettingsCard(title: "Previews", footer: "Rest the pointer on a poster for a moment and its trailer (from TMDB, via YouTube) plays at the top of Movies and Series.") {
            SettingRow(title: "Trailer previews") {
                Toggle("", isOn: $settings.trailerPreviews).labelsHidden().toggleStyle(.switch)
            }
            SettingRow(title: "Trailer sound", detail: "Off: trailers play muted", last: true) {
                Toggle("", isOn: $settings.trailerSound).labelsHidden().toggleStyle(.switch)
            }
        }
        .onAppear { key = settings.tmdbKey }
    }

    private func serviceToggle(_ id: String) -> some View {
        Toggle("", isOn: Binding(
            get: { settings.trendingServices.contains(id) },
            set: { on in if on { settings.trendingServices.insert(id) } else { settings.trendingServices.remove(id) } }
        )).labelsHidden().toggleStyle(.switch)
    }

    private func save() {
        let k = key.trimmingCharacters(in: .whitespacesAndNewlines)
        guard k != settings.tmdbKey else { return }
        settings.tmdbKey = k
        trending.reset()
    }
}

// MARK: - Sports

/// My teams: pick a league, then star teams. Your teams are pinned first in Sports, shown in the
/// score strip, and get kick-off and close-game alerts. (Starring moved here from the game screen,
/// where opening a game could star a team by accident.)
private struct MyTeamsCard: View {
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var store: SportsStore
    @State private var league = League.all.first?.id ?? "nhl"
    @State private var teams: [SportsTeam] = []
    @State private var loading = false
    @State private var failed = false
    @State private var search = ""

    private var enabled: [League] { League.all.filter { !settings.sportsOff.contains($0.id) } }

    var body: some View {
        SettingsCard(title: "My teams", footer: "Star the teams you follow. They're pinned first in Sports, shown in the score strip, and get alerts.") {
            HStack(spacing: 10) {
                Picker("League", selection: $league) {
                    ForEach(enabled) { l in
                        let n = store.favorites.filter { $0.hasPrefix(l.id + ":") }.count
                        Text(n > 0 ? "\(l.name) (\(n))" : l.name).tag(l.id)
                    }
                }
                .labelsHidden().frame(width: 220)
                TextField("Search teams", text: $search).textFieldStyle(.roundedBorder).frame(maxWidth: 220)
                Spacer()
                Text("\(store.favorites.count) starred").font(.caption).foregroundStyle(Theme.textDim)
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            Divider().overlay(Theme.stroke)
            Group {
                if loading {
                    ProgressView().controlSize(.small).frame(maxWidth: .infinity).padding(20)
                } else if failed || teams.isEmpty {
                    Text(failed ? "Couldn't load the teams. Check your connection." : "No teams listed for this league.")
                        .font(.callout).foregroundStyle(Theme.textDim).frame(maxWidth: .infinity).padding(20)
                } else {
                    let shown = teams.filter { search.isEmpty || $0.name.localizedCaseInsensitiveContains(search) || $0.abbr.localizedCaseInsensitiveContains(search) }
                    ScrollView {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 210), spacing: 6)], spacing: 6) {
                            ForEach(shown, id: \.id) { t in
                                let on = store.isFavorite(t, league: league)
                                Button { store.toggleFavorite(t, league: league) } label: {
                                    HStack(spacing: 8) {
                                        if let l = t.logo { RemoteImage(url: l, maxPixel: 48).frame(width: 20, height: 20) }
                                        Text(t.name).font(.system(size: 12.5, weight: on ? .bold : .regular)).lineLimit(1)
                                        Spacer(minLength: 4)
                                        Image(systemName: on ? "star.fill" : "star").foregroundStyle(on ? Color.yellow : Theme.textDim)
                                    }
                                    .padding(.horizontal, 10).frame(height: 32)
                                    .background(on ? Theme.text.opacity(0.1) : .clear, in: RoundedRectangle(cornerRadius: 9))
                                    .contentShape(RoundedRectangle(cornerRadius: 9))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(12)
                    }
                    .frame(maxHeight: 320)
                }
            }
        }
        .task(id: league) {
            if !enabled.contains(where: { $0.id == league }), let f = enabled.first { league = f.id; return }
            guard let l = League.byId[league] else { return }
            loading = true; failed = false; teams = []
            do { teams = try await ESPN.teams(l) } catch { failed = true }
            loading = false
        }
    }
}

private struct SportsPane: View {
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        MyTeamsCard()
        SettingsCard(title: "Alerts", footer: "Alerts show at the top of any screen with a Watch button.") {
            SettingRow(title: "Sports alerts", detail: "Kick-offs and close finishes", last: true) {
                menu($settings.sportsAlerts, [("favorites", "My teams only"), ("all", "My teams + close games everywhere"), ("off", "Off")])
            }
        }
        SettingsCard(title: "OHL and QMJHL", footer: "These come from TheSportsDB. Its free key shows only a few games per league each day, with no box scores or standings. A personal key from thesportsdb.com removes the limit.") {
            SettingRow(title: "TheSportsDB key", detail: "Optional", last: true) {
                TextField("Free key", text: $settings.sportsDBKey).textFieldStyle(.roundedBorder).frame(width: 180)
            }
        }
        SettingsCard(title: "Leagues", footer: "Scores come from ESPN's free public feed. Leagues you switch off are hidden from Sports and never downloaded. Scores update while Sports is open, and in the background only for alerts.") {
            HStack {
                Button("Show all") { settings.sportsOff = [] }
                Button("Hide all") { settings.sportsOff = Set(League.all.map(\.id)) }
                Spacer()
            }
            .padding(.horizontal, 16).padding(.vertical, 10)
            Divider().overlay(Theme.stroke)
            ForEach(League.all) { league in
                SettingRow(title: league.name, detail: league.sport, last: league.id == League.all.last?.id) {
                    Toggle("", isOn: Binding(
                        get: { !settings.sportsOff.contains(league.id) },
                        set: { on in if on { settings.sportsOff.remove(league.id) } else { settings.sportsOff.insert(league.id) } }
                    )).labelsHidden().toggleStyle(.switch)
                }
            }
        }
    }
}

// MARK: - Live TV

private struct LivePane: View {
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        SettingsCard(title: "Streams", footer: "MPEG-TS works with every provider. HLS can be steadier on weak connections if your provider supports it.") {
            SettingRow(title: "Stream format") {
                menu($settings.streamFormat, [("ts", "MPEG-TS (.ts)"), ("m3u8", "HLS (.m3u8)")])
            }
            SettingRow(title: "Channel switch delay", detail: "Pause before a channel opens while browsing with ↑ ↓.", last: true) {
                menu($settings.zapDelay, [(0, "None"), (150, "Short"), (250, "Normal"), (500, "Long"), (800, "Very long")])
            }
        }
        SettingsCard(title: "Channel list") {
            SettingRow(title: "Sort channels") {
                menu($settings.channelSort, [("provider", "Provider order"), ("number", "Channel number"), ("name", "Name (A–Z)")])
            }
            SettingRow(title: "Show channel numbers") { Toggle("", isOn: $settings.showNumbers).labelsHidden().toggleStyle(.switch) }
            SettingRow(title: "Show channel logos") { Toggle("", isOn: $settings.showLogos).labelsHidden().toggleStyle(.switch) }
            SettingRow(title: "Show programme progress") { Toggle("", isOn: $settings.showProgress).labelsHidden().toggleStyle(.switch) }
            SettingRow(title: "Show quality and ping badges", last: true) { Toggle("", isOn: $settings.showBadges).labelsHidden().toggleStyle(.switch) }
        }
    }
}

// MARK: - Groups (hide / reorder / lock)

private struct GroupsPane: View {
    let api: XtreamAPI
    @ObservedObject var live: LiveStore
    @EnvironmentObject var settings: AppSettings
    @State private var kind = "live"
    @State private var vod: [Category] = []
    @State private var series: [Category] = []
    /// The group last moved with the arrows; the list keeps it on screen and highlighted.
    @State private var moving: String?
    /// The group whose lock is being taken off, while its PIN is asked for.
    @State private var unlocking: Category?

    var body: some View {
        Picker("", selection: $kind) {
            Text("Live TV").tag("live"); Text("Movies").tag("vod"); Text("Series").tag("series")
        }
        .pickerStyle(.segmented).labelsHidden().frame(width: 320)

        let cats: [Category] = settings.ordered(kind == "live" ? live.categories : (kind == "vod" ? vod : series), kind: kind)
        SettingsCard(title: "Groups", footer: "Drag to reorder (or long-press a group in the sidebar). The eye hides a group everywhere; the lock puts it behind your PIN.") {
            HStack {
                Button("Show all") { for c in cats { settings.hiddenCategories.remove(kind + ":" + c.id) } }
                Button("Hide all") { for c in cats { settings.hiddenCategories.insert(kind + ":" + c.id) } }
                Spacer()
                if settings.hasCustomOrder(kind) {
                    Button("Reset order") { settings.resetOrder(kind) }
                }
            }
            .buttonStyle(.plain).foregroundStyle(Theme.accent).font(.callout)
            .padding(.horizontal, 16).padding(.vertical, 10)
            Divider().overlay(Theme.stroke)
            ScrollViewReader { proxy in
                List {
                    ForEach(cats) { c in groupRow(c, cats: cats, proxy: proxy).id(c.id) }
                        .onMove { from, to in
                            var ids = cats.map(\.id)
                            ids.move(fromOffsets: from, toOffset: to)
                            settings.setOrder(kind, ids: ids)
                        }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .frame(height: 460)
            }
        }
        .sheet(item: $unlocking) { c in
            PinSheet(title: "Enter your PIN to unlock this group") { ok in
                if ok { settings.lockedCategories.remove(kind + ":" + c.id) }
                unlocking = nil
            }
            .environmentObject(settings)
        }
        .task {
            if let c = try? await api.vodCategories() { vod = c }
            if let c = try? await api.seriesCategories() { series = c }
        }
    }

    /// Moves a group one place and scrolls so it stays in view while you keep moving it.
    private func shift(_ c: Category, _ step: Int, cats: [Category], proxy: ScrollViewProxy) {
        moving = c.id
        withAnimation(.easeInOut(duration: 0.15)) {
            settings.shiftCategory(kind, in: cats, id: c.id, step: step)
        }
        DispatchQueue.main.async {
            withAnimation(.easeInOut(duration: 0.15)) { proxy.scrollTo(c.id, anchor: .center) }
        }
    }

    private func groupRow(_ c: Category, cats: [Category], proxy: ScrollViewProxy) -> some View {
        let key = kind + ":" + c.id
        let hidden = settings.hiddenCategories.contains(key)
        let locked = settings.lockedCategories.contains(key) || (settings.lockAdult && AppSettings.looksAdult(c.name))
        let isMoving = moving == c.id
        return HStack(spacing: 12) {
            Image(systemName: "line.3.horizontal").foregroundStyle(isMoving ? Theme.accent : Theme.textDim)
            Text(c.name).lineLimit(1).foregroundStyle(hidden ? Theme.textDim : Theme.text)
                .fontWeight(isMoving ? .semibold : .regular)
            Spacer()
            Button { shift(c, -1, cats: cats, proxy: proxy) } label: { Image(systemName: "chevron.up") }
                .buttonStyle(.plain).foregroundStyle(Theme.textDim).help("Move up")
                .disabled(cats.first?.id == c.id)
            Button { shift(c, 1, cats: cats, proxy: proxy) } label: { Image(systemName: "chevron.down") }
                .buttonStyle(.plain).foregroundStyle(Theme.textDim).help("Move down")
                .disabled(cats.last?.id == c.id)
            Button {
                if !locked { settings.lockedCategories.insert(key) }
                else if settings.unlocked { settings.lockedCategories.remove(key) }
                else { unlocking = c }   // taking a lock off needs the PIN
            } label: {
                Image(systemName: locked ? "lock.fill" : "lock.open").foregroundStyle(locked ? Theme.cyan : Theme.textDim)
            }
            .buttonStyle(.plain)
            .disabled(!settings.hasPIN)
            .help(settings.hasPIN ? "Lock behind PIN" : "Set a PIN under Parental Control first")
            Button {
                if hidden { settings.hiddenCategories.remove(key) } else { settings.hiddenCategories.insert(key) }
            } label: {
                Image(systemName: hidden ? "eye.slash" : "eye").foregroundStyle(hidden ? Theme.textDim : Theme.text)
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 4)
        .padding(.horizontal, 6)
        .background(isMoving ? RoundedRectangle(cornerRadius: 8).fill(Theme.accentSoft) : nil)
        .listRowBackground(Color.clear)
    }
}

// MARK: - Guide

private struct GuidePane: View {
    @ObservedObject var live: LiveStore
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        SettingsCard(title: "TV Guide", footer: "Use the time shift if guide times are off by a few hours compared with what's on.") {
            SettingRow(title: "Guide time shift", detail: shiftText) {
                Stepper("", value: $settings.epgShiftHours, in: -12...12, step: 0.5).labelsHidden()
                    .onChange(of: settings.epgShiftHours) { _, _ in Task { await live.refreshEPG() } }
            }
            SettingRow(title: "Hours shown in the guide") {
                menu($settings.guideHours, [(1, "1 hour"), (2, "2 hours"), (3, "3 hours"), (4, "4 hours"), (6, "6 hours")])
            }
            SettingRow(title: "Update guide automatically") {
                menu($settings.epgRefreshMinutes, refreshIntervals)
            }
            SettingRow(title: "Update guide now", detail: lastUpdated(settings.lastEPGUpdate), last: true) {
                Button(live.epgUpdating ? "Updating…" : "Update") { Task { await live.refreshEPG() } }
                    .disabled(live.epgUpdating)
            }
        }
    }

    private var shiftText: String {
        let h = settings.epgShiftHours
        if h == 0 { return "No shift" }
        return (h > 0 ? "+" : "") + (h == h.rounded() ? String(Int(h)) : String(h)) + " hours"
    }
}

// MARK: - Player

private struct PlayerPane: View {
    @EnvironmentObject var settings: AppSettings
    private let langs: [(String, String)] = [("", "Default"), ("eng", "English"), ("fre,fra", "French"), ("spa", "Spanish"),
        ("ger,deu", "German"), ("ita", "Italian"), ("por", "Portuguese"), ("ara", "Arabic"), ("srp,hrv,bos", "Serbian / Croatian / Bosnian"),
        ("tur", "Turkish"), ("pol", "Polish"), ("dut,nld", "Dutch"), ("hin", "Hindi")]

    var body: some View {
        SettingsCard(title: "Playback", footer: "Changes apply the next time a stream opens.") {
            SettingRow(title: "Hardware decoding", detail: "Uses the Mac's video chip. Turn off if you see glitches.") {
                Toggle("", isOn: $settings.hardwareDecoding).labelsHidden().toggleStyle(.switch)
            }
            SettingRow(title: "Live TV buffer", detail: "More buffer means fewer stalls but slower start. Movies and series always load as far ahead as they can.") {
                menu($settings.bufferSeconds, [(2, "2 seconds"), (5, "5 seconds"), (10, "10 seconds"), (20, "20 seconds"), (30, "30 seconds"), (60, "60 seconds")])
            }
            SettingRow(title: "Live rewind", detail: "Pause and rewind the live channel you're watching. Uses up to 2 GB of storage per half hour while you watch.") {
                menu($settings.rewindMinutes, [(0, "Off"), (15, "15 minutes"), (30, "30 minutes"), (60, "1 hour"), (120, "2 hours")])
            }
            SettingRow(title: "Deinterlacing", detail: "Smooths older broadcast (interlaced) channels.") {
                menu($settings.deinterlace, [("auto", "Off"), ("on", "On")])
            }
            SettingRow(title: "Match frame rate", detail: "In full screen on a TV or external display, switches it to 50, 60 or 24 Hz to fit the video for smoother motion. The screen blinks once when it changes.") {
                menu($settings.matchFrameRate, [("fullscreen", "Full screen"), ("off", "Off")])
            }
            SettingRow(title: "Aspect ratio", last: true) {
                menu($settings.aspect, [("auto", "Original"), ("16:9", "16:9"), ("4:3", "4:3"), ("21:9", "21:9"), ("stretch", "Stretch to fill"), ("zoom", "Zoom to fill")])
            }
        }
        SettingsCard(title: "Audio & subtitles") {
            SettingRow(title: "Preferred audio language") { menu($settings.audioLanguage, langs) }
            SettingRow(title: "Preferred subtitle language") { menu($settings.subtitleLanguage, langs) }
            SettingRow(title: "Show subtitles by default") { Toggle("", isOn: $settings.subtitlesOn).labelsHidden().toggleStyle(.switch) }
            SettingRow(title: "Starting volume", detail: "\(Int(settings.defaultVolume))%", last: true) {
                Slider(value: $settings.defaultVolume, in: 0...130, step: 5).frame(width: 180)
            }
        }
        SettingsCard(title: "Movies & series") {
            SettingRow(title: "Skip back") { menu($settings.seekBack, [(5, "5 s"), (10, "10 s"), (15, "15 s"), (30, "30 s")]) }
            SettingRow(title: "Skip forward", last: true) { menu($settings.seekForward, [(10, "10 s"), (15, "15 s"), (30, "30 s"), (60, "60 s")]) }
        }
        SettingsCard(title: "External player", footer: "Hand streams to another app instead of ATV's player.") {
            SettingRow(title: "Play with") {
                menu($settings.externalPlayer, [("builtin", "ATV (built-in)")] + ExternalPlayer.options.map {
                    ($0.id, $0.name + (ExternalPlayer.isInstalled($0.id) ? "" : " (not installed)"))
                })
            }
            SettingRow(title: "User agent", detail: "Only change this if your provider asks you to.", last: true) {
                TextField("AdamTV/1.0", text: $settings.userAgent).textFieldStyle(.roundedBorder).frame(width: 220)
            }
        }
    }
}

// MARK: - Parental control

private struct ParentalPane: View {
    @EnvironmentObject var settings: AppSettings
    @State private var mode: Mode?

    enum Mode: String, Identifiable { case set, verifyToChange, verifyToRemove, verifyToUnlockAdult; var id: String { rawValue } }

    var body: some View {
        SettingsCard(title: "PIN", footer: "Lock groups under Settings → Groups. Locked groups stay hidden from “All” until you enter the PIN.") {
            if settings.hasPIN {
                SettingRow(title: "PIN is on", detail: settings.unlocked ? "Unlocked until ATV quits" : "Locked groups need the PIN") {
                    HStack {
                        if settings.unlocked { Button("Lock now") { settings.unlocked = false } }
                        Button("Change") { mode = .verifyToChange }
                        Button("Turn off") { mode = .verifyToRemove }
                    }
                }
            } else {
                SettingRow(title: "Set a PIN", detail: "4 to 8 digits") {
                    Button("Set PIN") { mode = .set }
                }
            }
            SettingRow(title: "Lock adult groups automatically", detail: "Groups named Adult, XXX or 18+.", last: true) {
                Toggle("", isOn: Binding(get: { settings.lockAdult }, set: { on in
                    if !on && !settings.unlocked { mode = .verifyToUnlockAdult } else { settings.lockAdult = on }
                })).labelsHidden().toggleStyle(.switch).disabled(!settings.hasPIN)
            }
        }
        .sheet(item: $mode) { m in
            switch m {
            case .set:
                PinSheet(title: "Choose a new PIN", verify: false, onPin: { settings.setPIN($0) }) { _ in mode = nil }
            case .verifyToChange:
                PinSheet(title: "Enter your current PIN") { ok in mode = ok ? .set : nil }
            case .verifyToUnlockAdult:
                PinSheet(title: "Enter your PIN to turn this off") { ok in if ok { settings.lockAdult = false }; mode = nil }
            case .verifyToRemove:
                PinSheet(title: "Enter your PIN to turn it off") { ok in if ok { settings.setPIN("") }; mode = nil }
            }
        }
    }
}

// MARK: - Storage

private struct StoragePane: View {
    @ObservedObject var live: LiveStore
    @EnvironmentObject var settings: AppSettings
    @EnvironmentObject var library: Library
    @State private var done: String?
    @State private var confirmReset = false

    var body: some View {
        SettingsCard(title: "Storage", footer: done) {
            SettingRow(title: "Clear image cache", detail: "Channel logos and posters download again.") {
                Button("Clear") {
                    URLCache.shared.removeAllCachedResponses()
                    ImageLoader.shared.clear()
                    done = "Image cache cleared."
                }
            }
            SettingRow(title: "Clear saved lists", detail: "Channels, movies and series reload from the server.") {
                Button("Clear") {
                    Task { await DiskCache.shared.clear(); await live.updatePlaylist(); done = "Saved lists cleared." }
                }
            }
            SettingRow(title: "Clear watch history") {
                Button("Clear") { library.clearHistory(); done = "History cleared." }
            }
            SettingRow(title: "Forget channel quality and ping data") {
                Button("Clear") {
                    live.quality = [:]; live.probes = [:]
                    UserDefaults.standard.removeObject(forKey: "quality")
                    done = "Quality data cleared."
                }
            }
            SettingRow(title: "Reset all settings", detail: "Keeps your playlists, favorites and history. ATV will quit.", last: true) {
                Button("Reset…", role: .destructive) { confirmReset = true }
                    .confirmationDialog("Reset all settings and quit?", isPresented: $confirmReset) {
                        Button("Reset and Quit", role: .destructive) { settings.resetAll() }
                    }
            }
        }
    }
}

// MARK: - About

extension AboutPane {
    var updateStatus: String {
        if let a = updater.available { return "Version \(a.version) is available" }
        switch updater.state {
        case .checking: return "Checking…"
        case .upToDate: return "You're up to date"
        case .downloading(let p): return "Downloading… \(Int(p * 100))%"
        case .installing: return "Installing…"
        case .failed(let m): return m
        case .idle: return "Version \(Updater.currentVersion)"
        }
    }
}

private struct AboutPane: View {
    @EnvironmentObject var session: Session
    @EnvironmentObject var settings: AppSettings
    @ObservedObject var updater = Updater.shared
    private static let date: DateFormatter = { let f = DateFormatter(); f.dateStyle = .long; return f }()

    var body: some View {
        HStack(spacing: 16) {
            Image(nsImage: NSApp.applicationIconImage).resizable().frame(width: 72, height: 72)
            VStack(alignment: .leading, spacing: 4) {
                Text("ATV").font(.title2.weight(.heavy))
                Text("Version \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev")")
                    .foregroundStyle(Theme.textDim)
            }
        }
        SettingsCard(title: "Updates", footer: "Updates download from the ATV release page and install in place. The Fire Stick app gets the same releases.") {
            SettingRow(title: "Check for updates automatically") {
                Toggle("", isOn: $settings.autoUpdateCheck).labelsHidden().toggleStyle(.switch)
            }
            SettingRow(title: updateStatus, last: true) {
                HStack {
                    if updater.available != nil {
                        Button("Update & Restart") { updater.install() }
                    }
                    Button("Check now") { Task { await updater.check(manual: true); updater.dismissed = false } }
                        .disabled(updater.state == .checking)
                }
            }
        }
        SettingsCard(title: "Account") {
            SettingRow(title: "Playlist") { Text(session.active?.name ?? "–").foregroundStyle(Theme.textDim) }
            SettingRow(title: "Username") { Text(session.api?.credentials.username ?? "–").foregroundStyle(Theme.textDim) }
            SettingRow(title: "Status") { Text(session.account?.status.capitalized ?? "–").foregroundStyle(Theme.textDim) }
            SettingRow(title: "Expires") {
                Text(session.account?.expiry.map { Self.date.string(from: $0) } ?? "Never / unknown").foregroundStyle(Theme.textDim)
            }
            SettingRow(title: "Connections allowed", last: true) {
                Text(session.account?.maxConnections ?? "–").foregroundStyle(Theme.textDim)
            }
        }
    }
}


// MARK: - Appearance

private struct AppearancePane: View {
    @EnvironmentObject var settings: AppSettings

    var body: some View {
        SettingsCard(title: "Colour themes", footer: "Pick a theme, then fine-tune any colour below.") {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 120), spacing: 12)], spacing: 12) {
                ForEach(Palette.presets, id: \.name) { preset in
                    Button { withAnimation(.easeInOut(duration: 0.2)) { settings.palette = preset.palette } } label: {
                        VStack(spacing: 8) {
                            ZStack {
                                RoundedRectangle(cornerRadius: 10).fill(Color(hex: preset.palette.background))
                                RoundedRectangle(cornerRadius: 6)
                                    .fill(LinearGradient(colors: [Color(hex: preset.palette.highlight1), Color(hex: preset.palette.highlight2)],
                                                         startPoint: .topLeading, endPoint: .bottomTrailing))
                                    .frame(width: 54, height: 20)
                                Text("Aa").font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(Color(hex: preset.palette.text))
                                    .offset(y: 20)
                            }
                            .frame(height: 70)
                            .overlay(RoundedRectangle(cornerRadius: 10)
                                .stroke(settings.palette == preset.palette ? Theme.accent : Theme.stroke,
                                        lineWidth: settings.palette == preset.palette ? 2 : 1))
                            Text(preset.name).font(.caption.weight(.semibold))
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
        }

        SettingsCard(title: "Custom colours", footer: "Highlights colour the selected tab, buttons, the playing channel and progress bars.") {
            colorRow("Highlight", detail: "Main highlight colour", key: \.highlight1)
            colorRow("Second highlight", detail: "Blends with the first in gradients", key: \.highlight2)
            colorRow("Background", detail: "Behind every screen", key: \.background)
            colorRow("Text", detail: "Titles and labels (faded for secondary text)", key: \.text)
            SettingRow(title: "Reset to the original colours", last: true) {
                Button("Reset") { settings.palette = Palette.standard }
            }
        }
    }

    private func colorRow(_ title: String, detail: String, key: WritableKeyPath<Palette, String>) -> some View {
        SettingRow(title: title, detail: detail) {
            ColorPicker("", selection: Binding(
                get: { Color(hex: settings.palette[keyPath: key]) },
                set: { settings.palette[keyPath: key] = $0.hex }
            ), supportsOpacity: false)
            .labelsHidden()
        }
    }
}
