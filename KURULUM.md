# Jarvis Asistan — Samsung Galaxy A23 Kurulum Rehberi

Bu proje, kendi sesinle özel uyandırma kelimesi ("Jarvis" veya istediğin herhangi bir kelime) kaydedip telefonundaki bilgilere erişebilen yerel bir Android uygulamasıdır.

## 1. Gemini API Anahtarı Al
1. [Google AI Studio](https://aistudio.google.com/) adresine girip ücretsiz bir **API Key** oluştur.

## 2. Projeyi Derle ve Telefona Yükle
1. Bilgisayarına **Android Studio** kur.
2. Bu klasörü (`JarvisAssistant`) Android Studio ile **Open** diyerek aç ve Gradle senkronizasyonunun bitmesini bekle.
3. Samsung Galaxy A23'te **Ayarlar > Telefon hakkında > Yazılım bilgileri > Yapım numarası** üzerine 7 kez dokunarak Geliştirici Seçeneklerini aç, ardından **USB hata ayıklama**yı aktif et.
4. Telefonu USB kablosuyla bilgisayara bağla ve Android Studio'da üstteki **Run (▶)** butonuna bas.

## 3. Uygulama İçi İlk Ayarlar
1. Uygulamayı aç ve **Gemini API Anahtarı**nı yapıştır.
2. **İzinleri Ver**, **Bildirim İzni** ve **Pil İzni** butonlarıyla gerekli izinleri onayla.
3. **Sesini Kaydet** butonuna basarak 1.6 saniye içinde kendi seçtiğin uyandırma kelimesini (ör. *"Jarvis"*) 3 kez kaydet.
4. **Jarvis'i Başlat (Arka Plan)** butonuna bas. Artık seçtiğin kelimeyi söylediğinde uygulama uyanır, komutunu dinler, telefon araçlarını kullanarak yanıtlar ve sesli okur.
