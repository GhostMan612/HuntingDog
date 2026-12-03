# Hunting Dog — Phase 0 Master Architecture

## 1. Hard Invariants

1. **Two-Database Isolation**
   - `atlas_ref.db` (Read-Only): Offline survival manual (FTS5), first-aid protocols, edible/poisonous flora, Minnesota DNR hunting seasons, WMAs, and lake catch/slot limits. Replaced atomically on pack update; never stores user data.
   - `field_vault.db` (SQLCipher AES-256, `allowBackup="false"`): Tactical pins (trail cams, stands/blinds, traps, blood trails, secret fishing spots), encrypted field journal, EXIF-stripped local media pointers, offline GPX breadcrumb tracks, drone mission logs, and Sovereign Mantle E2EE mesh state.
2. **Commercial Dual-Edition Boundary (`flavorDimensions += "edition"`)**
   - Shared UI and domain code read only `StateFlow<EntitlementSnapshot>` from `EntitlementRepository`.
   - `app/src/free/` implements `EditionEntitlementProvider` with a 14-day Pro Trial and a narrow `BillingAdapter` (Play Billing / Samsung IAP / Amazon / license key).
   - `app/src/pro/` compiles `EntitlementTier.LIFETIME_PRO` with zero billing dependencies or paywall UI.
3. **Narrow Hardware & External Interfaces**
   - `HoundAiEngine`: Wraps on-device `llama.cpp` GGUF + KV-prefix caching (`filesDir/persona/{soul,intent,memory}.md`) + deterministic tool-calling router for the Hound Voice Orb.
   - `MantleMeshTransport`: Wraps Sovereign Mantle CBOR/Ed25519 offline sync over BLE, Wi-Fi Direct, QR pin-pack export, and Meshtastic LoRa.
   - `DroneController`: Wraps autonomous GPS waypoint -> photo -> Return-to-Home missions. Ships `DjiDroneAdapter` (DJI Mobile SDK) and `SimulatedDroneAdapter` (deterministic CI/offline testing) behind a mandatory FAA VLOS + Minnesota DNR active-season compliance interlock.
   - `ParcelLayerProvider`: Serves free PAD-US / MN DNR WMA public-land vector tiles plus pluggable commercial parcel/owner providers for Pro users.
4. **Field UX Restraint**
   - Red-Light Night Mode (`HuntingDogTheme(nightVisionMode = true)`) preserves dark adaptation in pre-dawn stands.
   - Secret Fishing Spots default to `visibility = PRIVATE_VAULT` and are excluded from mesh broadcasts unless explicitly selected per-peer.
