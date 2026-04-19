# Firebase Security Rules — Solo Test

Bu dizin, Realtime Database güvenlik kurallarının versiyonlanmış halini içerir.
Kuralları Firebase Console'dan elle düzenlemeyin; bu dosyayı güncelleyip deploy edin.

## Deploy

```bash
# İlk kurulum (bir kez):
npm install -g firebase-tools
firebase login
firebase use solo-test-game-4b132

# Kuralları yükle:
cd firebase
firebase deploy --only database
```

## Kuralların Özeti

| Yol | Okuma | Yazma |
|---|---|---|
| `/` (root) | ❌ | ❌ |
| `/leaderboard` | ✅ (herkese açık) | ❌ (liste yazımı kapalı) |
| `/leaderboard/$entryId` | — | ✅ sadece auth'lu kullanıcı, sadece yeni kayıt |
| `/rateLimits/$uid` | Sadece sahibi | Sadece sahibi |

## Zorlanan Kısıtlar

- **Anonim auth zorunlu** — `auth.token.firebase.sign_in_provider == 'anonymous'`
- **Immutable kayıtlar** — `!data.exists()` → mevcut bir kaydın üzerine yazılamaz, güncellenemez, silinemez
- **Timestamp 5 dakika içinde** — geçmişe/geleceğe yazma engeli (replay attack koruması)
- **Şema zorlaması** — 8 zorunlu alan, `$other` alanları reddediliyor
- **Skor tutarlılığı** — `score` değeri `remainingPegs`'e matematiksel olarak bağlı; client manipülasyonu imkansız
- **Mantıklı aralıklar** — `remainingPegs ∈ [1,32]`, `moves ∈ [1,200]`, `gameTimeSeconds ∈ [5,7200]`
- **İsim filtresi** — `< > " ' \` karakterleri engelli (XSS/injection koruması), 1-20 karakter
- **Tarih formatı** — `dd.MM.yyyy` regex
- **Indexing** — `remainingPegs`, `gameTimeSeconds`, `score`, `timestamp`, `dateOnly` üzerinden query index

## Client-Side Sorumlulukları (bir sonraki iterasyon)

1. `FirebaseAuth.getInstance().signInAnonymously()` çağrısı MainActivity'e eklenmeli
2. `uid` alanı payload'a eklenmeli
3. App Check etkinleştirilmeli (Play Integrity sağlayıcısı)
4. Liderlik okunurken `.limitToFirst(50)` kullanılarak tüm tablo çekilmemeli

## Genişletme Önerileri

### Eski kayıtları otomatik sil (TTL)
Realtime Database native TTL desteklemez. Cloud Functions ile haftalık temizlik:

```javascript
exports.cleanup = functions.pubsub.schedule('every 168 hours').onRun(async () => {
  const cutoff = Date.now() - 90 * 24 * 60 * 60 * 1000; // 90 gün
  const snap = await admin.database().ref('leaderboard')
    .orderByChild('timestamp').endAt(cutoff).once('value');
  const updates = {};
  snap.forEach(child => { updates[child.key] = null; });
  await admin.database().ref('leaderboard').update(updates);
});
```

### Server-side skor hesaplaması (en güvenli)
Client `remainingPegs` ve `moves` yazar; Cloud Function `score` alanını hesaplayıp ekler.
Bu yöntemde skor formülü asla client'ta olmaz.
