# Dobliva

**Tus dos redes, vivas a la vez.**

Dobliva es una app Android sin root que usa el **Wi-Fi y los datos móviles al mismo
tiempo**: cada conexión nueva sale por una de las dos redes, repartidas según la
velocidad real de cada una. Si una red cae, las conexiones nuevas siguen por la otra.

## Descargar

Ve a [Releases](../../releases) y descarga **Dobliva-v1.0.0.apk** en tu teléfono.
Ábrelo e instálalo (Android 8.0 o más nuevo). Al encenderla por primera vez, Android
pide permiso de VPN: toca **Aceptar**.

## Cómo funciona

Android normalmente apaga los datos móviles cuando hay Wi-Fi. Dobliva mantiene las
dos redes vivas y levanta una **VPN local** (sin servidor externo, sin cuenta):
todo el tráfico entra al túnel y el motor abre cada conexión por Wi-Fi o por datos.

El motor de red es el de [net-merge para Android](https://github.com/net-merge/android)
(licencia MIT, ver `THIRD_PARTY_NOTICES.md`), compilado con gomobile. La interfaz,
el diseño y el resto de la app son propios de Dobliva.

Modos:

1. **Equilibrio inteligente** — reparte según la velocidad medida de cada red.
2. **Velocidad máxima** — las dos redes a fondo, sin límites.
3. **Respaldo automático** — el Wi-Fi manda; los datos solo entran si el Wi-Fi
   cae o va lento.

## Límites honestos

- El reparto es **por conexión**, no por paquete: ayuda en descargas por partes,
  páginas web y speedtest multiconexión. Una sola descarga, un video o un juego
  **no** se parten entre las dos redes y no van más rápido.
- **Gasta datos móviles aunque estés en Wi-Fi.** Vigila tu plan.
- Android solo permite **una VPN activa**: Dobliva desplaza a otras VPN
  (bloqueadores con VPN, etc.) mientras está encendida.
- Consume más batería: dos radios activas y la VPN siempre encendida.
- Algunas sesiones atadas a una IP pueden fallar, porque cada conexión puede
  salir con una IP pública distinta.

## Estado (Fase 1)

- ✅ Motor dual Wi-Fi + datos, encender/apagar, estadísticas reales, 3 modos.
- 🚧 Bloqueador de anuncios DNS dentro del túnel (Fase 2): la pantalla existe y
  guarda tus listas, pero todavía no bloquea.
- 🚧 Firewall por app con Shizuku (Fase 3): las reglas se guardan, todavía no
  se aplican.

La app dice esto mismo en cada pantalla, sin números inventados.

## Compilar

El workflow de GitHub Actions (`.github/workflows/build.yml`) compila el motor Go
con gomobile y luego el APK con Gradle. La firma de release sale de los Secrets
del repo (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`);
sin ellos, el APK sale con firma de depuración.

## Licencias

Motor net-merge: MIT (atribución en `THIRD_PARTY_NOTICES.md`).
