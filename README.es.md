# MTProto Proxy Finder

[English](README.md) · [فارسی](README.fa.md) · [Русский](README.ru.md) · [中文](README.zh-CN.md)

Aplicación de Android que encuentra proxies MTProto de Telegram que funcionan desde canales públicos, los prueba de verdad y te muestra los más rápidos.

Recopila enlaces de proxies desde las páginas de vista previa web de canales de Telegram y luego prueba cada proxy con MTProto (conexión + ping). Los proxies que funcionan se guardan y se ordenan por velocidad. No hay ajustes de búsqueda que tocar: la aplicación elige valores sensatos según tu dispositivo y tu conexión, así que un teléfono lento o una conexión lenta termina rápido en vez de quedarse girando.

## Características

- Busca proxies MTProto en canales públicos de Telegram (por defecto: ProxyMTProto, darkproxy, webproxy)
- Prueba cada proxy de verdad con MTProto y muestra los más rápidos que funcionan
- Comprueba manualmente un enlace de proxy
- Analiza enlaces pegados en lote
- Copia, comparte o abre un proxy con un toque
- Si el acceso directo a Telegram falla, la aplicación te avisa de que necesitas un proxy o una VPN para llegar
- Interfaz en inglés, persa, ruso, chino y español

## Descargar

Obtén el APK más reciente en la [página de versiones](https://github.com/FossilizedProgrammer/mtproto-finder/releases). Cada versión publica tres compilaciones:

- `arm64-v8a` — para teléfonos ARM de 64 bits (la mayoría de los teléfonos modernos)
- `armeabi-v7a` — para teléfonos ARM de 32 bits
- `universal` — contiene ambas arquitecturas ARM

Instala la compilación que corresponda a tu teléfono, o usa `universal` si no estás seguro.

## Cómo funciona

El núcleo de búsqueda está escrito en Go (`finderlib/`, con gomobile) y se comparte con la interfaz de Android (Kotlin). Él:

1. Descarga las páginas de vista previa web de los canales elegidos y extrae los candidatos a proxy.
2. Prueba cada candidato con MTProto (resolución + ping) con un tiempo de espera elegido automáticamente.
3. Conserva los proxies que funcionan e informa de los más rápidos, con el progreso en directo en la aplicación.

## Compilar desde el código fuente

GitHub Actions lo compila todo en cada etiqueta `v*`: compila `finderlib.aar` desde el código Go con gomobile y luego genera APK de release firmados para `armeabi-v7a`, `arm64-v8a` y `universal`, que publica como versión de GitHub.

Para compilar en local necesitas Go, JDK 17 y el Android SDK con el NDK 27.2.12479018:

```bash
cd finderlib
go tool gomobile bind -target=android/arm,android/arm64 -androidapi 21 -o ../app/libs/finderlib.aar .
cd ..
./build-release.sh          # las tres variantes en ./dist/
./build-release.sh arm64-v8a  # solo una variante
```

La firma de la release usa `keystore/release.jks` y `keystore.properties` (los crea `build-release.sh` en la primera ejecución si faltan). Estos archivos nunca se suben al repositorio; en CI la firma se hace con secretos de GitHub.

## Licencia

Proyecto de uso personal. Todavía no hay archivo de licencia: todos los derechos reservados salvo indicación contraria.
