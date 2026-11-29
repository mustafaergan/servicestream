# MyDebug Service Stream

IDE'den çalıştırdığınız Java uygulamasının web servis trafiğini gösteren ve yakalanan herhangi bir isteği tek tıkla
yeniden göndermenizi sağlayan bir IntelliJ IDEA eklentisi. [English](README.md)

Kurulum:

- **IntelliJ IDEA** (2025.1+): [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/36543-mydebug-service-stream)
- **VS Code**: [Visual Studio Marketplace](https://marketplace.visualstudio.com/items?itemName=optona.mydebug-service-stream) (*Debugger for Java* gerekir)
- **Eclipse** (2024-09+, Java 21): [Eclipse Marketplace](https://marketplace.eclipse.org/content/mydebug-service-stream) ya da güncelleme sitesi
  `https://mustafaergan.github.io/servicestream/eclipse/`

[![Tanıtım videosu](docs/poster-tr.jpg)](https://mustafaergan.github.io/servicestream/tr.html)

[78 saniyelik tanıtım videosunu izleyin](https://mustafaergan.github.io/servicestream/tr.html).

- **Incoming (gelen)** – uygulamanızın aldığı istekler (servlet, Spring MVC, JAX-RS, SOAP uç noktaları).
- **Outgoing (giden)** – uygulamanızın başka servislere yaptığı çağrılar (REST ve SOAP).
- **Yeniden gönderme** – ▶ tuşuna basın ya da satıra çift tıklayın. İsterseniz önce method, URL, başlık ve gövdeyi
  değiştirin. Yanıt hemen yanında görünür; JSON ve XML gövdeleri biçimlendirilir.
- **Dışa / içe aktarma** – bir ya da birden fazla satırı seçip JSON dosyasına aktarın; ekip arkadaşınız dosyayı içe
  aktarınca aynı satırları gönderilmeye hazır olarak görür. Dosya başlık ve gövdeleri yakalandığı gibi içerir
  (token ve parolalar dahil).
- **Dinlemeyi durdurma / başlatma** – araç çubuğundaki ilk tuş, uygulamayı yeniden başlatmadan listeleri duraklatır.

Kod değişikliği ya da proxy gerekmez: uygulama **Run** ya da **Debug** ile başlatıldığında küçük bir Java agent
kendiliğinden eklenir. HTTPS çağrıları şifrelenmeden önce yakalanır. Hiçbir veri makineden çıkmaz; agent IDE ile
yerel (loopback) soket üzerinden konuşur.

Desteklenen teknolojiler, derleme ve örnek proje için [README.md](README.md) dosyasına bakın.

## Lisans

Apache-2.0. [Byte Buddy](https://bytebuddy.net) (Apache-2.0) ile birlikte gelir.
