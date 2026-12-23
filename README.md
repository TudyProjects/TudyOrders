# TudyOrders

Oyuncuların istediği eşya için emanet (escrow) bakiyeli alım siparişi verebildiği, 4 adımlı Paper Dialog destekli alım siparişi pazarı eklentisi.

## Öne Çıkan Özellikler

- 54 slotluk sıralama, arama, Siparişlerim ve Teslim Al bölmeli sipariş pazarı
- 4 adımlı Paper Dialog ile yeni sipariş oluşturma (Eşya Seç → Miktar → Adet Fiyatı → İncele)
- 36 slotluk teslim sandığı: eşyayı bırakıp kapatınca anında Vault ödemesi ve alıcıya teslimat
- Tıklanabilir sohbet sipariş duyuruları ve yetki bazlı sipariş limiti (`tudyorder.limit.<sayı>`)
- İptal edilen siparişlerde kalan emanet bakiyenin otomatik iadesi + asenkron SQLite

## Komutlar

| Komut | Türkçe Alias | Açıklama |
| :--- | :--- | :--- |
| `/order [arama]` | `/siparis, /orders` | Sipariş pazarını açar veya eşya/oyuncu arar |
| `/tudyorder reload` | `—` | Yapılandırma ve mesaj dosyalarını yeniler |

## Yetkiler (Permissions)

| Yetki | Varsayılan | Açıklama |
| :--- | :---: | :--- |
| `tudyorder.admin` | `op` | Eklenti yapılandırmasını yenileme yetkisi |
| `tudyorder.limit.<sayı>` | `—` | Oyuncunun açabileceği maksimum sipariş sayısı |
| `tudyorder.limit.unlimited` | `op` | Sınırsız sipariş hakkı verir |

## Kurulum

### Gereksinimler
- Paper 26.4.1+ & Java 25
- Vault (ekonomi işlemleri için)

### Adımlar
1. En güncel `TudyOrders-1.0.jar` dosyasını [Releases](https://github.com/TudyProjects/TudyOrders/releases/latest) sayfasından indirin.
2. İndirdiğiniz `.jar` dosyasını sunucunuzun `plugins/` klasörüne atın.
3. Sunucuyu başlatın; `plugins/TudyOrders/` altında yapılandırma ve veri dosyaları otomatik oluşturulur.
4. `config.yml` üzerinden ayarları ve isteğe bağlı `auto-update: true` otomatik güncelleme seçeneğini düzenleyin.

---
**Geliştirici:** `tudy314` · **Seri:** [TudyProjects](https://github.com/TudyProjects)
