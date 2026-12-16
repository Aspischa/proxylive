# ProxyLive

Responsive Russian-language concept UI for a Telegram proxy companion. The frontend is a static app with a simulated connection state; it does not establish network tunnels or configure Telegram itself.

## Run locally

```sh
python3 -m http.server 4173 --bind 0.0.0.0
```

Then open `http://localhost:4173` (or the corresponding preview URL). No build step or dependencies are required.

## Prototype features

- Responsive overview, server list, and settings screens.
- Simulated connect/disconnect flow and demo metrics.
- Add a Telegram `tg://proxy` link or enter MTProto proxy details manually. Custom proxies are handed off to Telegram through its proxy link; saved settings persist in this browser's local storage.
- Demo locations are sample data only. The connect toggle for them is simulated. Production needs valid MTProto endpoints, secure credential storage, and a proper Telegram Mini App/backend integration.
