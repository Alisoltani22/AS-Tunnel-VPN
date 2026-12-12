OpenVPN A_S v2.6

Changes in this build:
- DNS page now has explicit «اتصال هوشمند» and «اتصال دستی» actions: smart uses the fastest available profile, manual activates the selected profile.
- Smart Advisor upgraded to a full connection command center with a health score, comprehensive scan, progressive diagnostics, expandable findings, safe/optional recommendations, and bulk apply. It evaluates VPN/server latency, accounts, DNS profiles and custom DNS, kill switch, PFS, secure mode, per-app routing, and connection state.
- DNS card removed from the home screen; DNS now lives only in Sidebar > "DNS Changer".
- DNS page redesigned like DNS Changer Pro: big one-tap connect button (DNS without VPN),
  selected profile + live ping, speed test, category chips (speed / gaming / security / family / Iran / custom),
  one card per profile sorted by ping, smart (auto) profile, add/remove custom DNS.
  Picking a profile while DNS is on re-applies it immediately.

Previous (v2.3):
- V2Ray removed completely (tab, servers, QR scanner, libv2ray.aar dependency, service).
- HTTP Proxy / Proxy Gateway removed completely.
- New: Sidebar > "شناسه IP شما" page: current public IP (copy), city, country + flag, ISP, refresh.
  Uses HTTPS only (ipwho.is, fallback ipinfo.io).
- Sidebar accounts redesigned: one compact line per account, collapsible groups, delete/retry in the ⋮ menu.
- Per-app settings: main on/off switch first, then two options:
  "selected apps use the VPN" / "selected apps do NOT use the VPN".
- Native OpenVPN is arm64-v8a only.

Android Studio: open the TunnelBearVPN folder and build the app module.
CodeRabbit integration test
