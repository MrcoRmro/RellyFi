# RellyFi

Reproductor de música **offline** para Android escrito en Kotlin, con descarga directa desde YouTube (`yt-dlp` + `FFmpeg`), reproducción sincronizada de videoclips, letras en tiempo real y una interfaz reactiva al color.

---

## Nota sobre las versiones 1.0 y 2.0

Queremos pedir una **disculpa sincera** a quienes probaron las primeras entregas (**v1.0** y **v2.0**). Ambos lanzamientos tuvieron un despliegue desprolijo, con errores de estabilidad, una arquitectura monolítica difícil de mantener y, sobre todo, **la ausencia de un sistema de notificaciones y actualización**, lo que obligaba a revisar manualmente si existía una nueva compilación.

Esta versión reorganiza por completo el proyecto en módulos independientes, corrige los fallos críticos de reproducción/descarga e incorpora detección automática de nuevas versiones publicadas en GitHub.

---

## Novedades del Rediseño

### Pantalla de Inicio y Artistas Principales
* **Sección de Artistas Principales:** Nueva fila dedicada en el inicio que agrupa tus artistas más escuchados con avatares circulares (personalizables o obtenidos automáticamente) y acceso a una vista de canal completa con sus temas locales, subidas y playlists de YouTube.
* **Accesos Rápidos y Recomendaciones:** Organización limpia de carpetas recientes, recomendaciones dinámicas y estadísticas de escucha integradas en la vista principal.

### Buscador Mejorado con Canales de YouTube
* **Panel Rectangular Desplegable:** Acceso directo desde la parte superior del Inicio con campo de búsqueda y dos acciones principales debajo: **Buscar** y **Descargar playlist por enlace**.
* **Resultados Priorizados por Canal:** Al buscar un artista o término, la app muestra primero los **Canales de YouTube** coincidentes (con avatar y vista previa del canal) seguidos por las **Canciones** listas para reproducir en streaming o descargar.

### Sistema de Líricas (Letras Sincronizadas)
* **Sincronización en Tiempo Real:** Obtención automática de letras `.lrc` (mediante LRCLIB y caché local en `Base-Lyrics`) con seguimiento línea por línea y salto directo al tocar cualquier verso.
* **Ajuste Fino y Subtítulos en Video:** Controles de desfase (`-0.5s` / `+0.5s`) para corregir tiempos al instante y visualización opcional como subtítulos flotantes al reproducir videoclips.

### Reproductor de Video (Modo TV)
* **Vinilo o Videoclip al Instante:** Toca el disco en el reproductor para alternar entre el vinilo animado y el reproductor de video sincronizado con la pista de audio.
* **Pantalla Completa y HUD Flotante:** Modo horizontal inmersivo con controles de transporte superpuestos, descarga directa del videoclip asociado y estética CRT opcional.

### Gestión Avanzada de Playlists y Descargas
* **Descarga de Playlists por Enlace:** Extracción rápida de listas completas en segundo plano mediante `WorkManager`, con indicador visual de progreso en onda sobre cada carpeta.
* **Edición por Lotes y Carátulas:** Modo de selección múltiple dentro de cada playlist (seleccionar todo, agregar a otra carpeta, renombrar o eliminar archivos) y editor de portadas personalizadas para canciones, carpetas y artistas.
* **Edición por Lotes y Carátulas:** Modo de selección múltiple dentro de cada playlist (seleccionar todo, agregar a otra carpeta, renombrar o eliminar archivos) y editor de portadas personalizadas para canciones, carpetas y artistas.

### Temas Dinámicos en Tiempo Real
* **Malla Animada Reactiva:** El fondo de ondas (`WaveMeshGradientView`) y los acentos de la interfaz adaptan su paleta de colores automáticamente a partir de la carátula de la canción en reproducción.
* **Sincronización con Video en Vivo:** En modo video, el motor extrae los colores dominantes de cada escena en tiempo real, con soporte para modo oscuro, claro o dinámico automático.

### Notificaciones de Actualización vía GitHub
* **Comprobación Automática al Iniciar:** `UpdateChecker` consulta los *Releases* oficiales del repositorio (`MrcoRmro/RellyFi`), envía una notificación del sistema cuando detecta una versión superior a la instalada y muestra un diálogo con acceso directo para descargar el nuevo `.apk`.

---

## Stack Técnico

* **Lenguaje:** Kotlin + Coroutines (`LifecycleScope`, `ViewModel`, `StateFlow`)
* **Motor Multimedia:** `MediaPlayer` en servicio en primer plano (`MediaSession`), `TextureView` para video y `Visualizer` para respuesta de audio
* **Extracción y Procesamiento:** `youtubedl-android` (`yt-dlp`) y `FFmpeg` embebidos
* **UI:** Vistas programáticas nativas con `CoordinatorLayout`, desenfoque/transparencias tipo *glass*, `Palette API` y `WorkManager`

---

## Compilación desde Terminal

```bash
git clone [https://github.com/MrcoRmro/RellyFi.git](https://github.com/MrcoRmro/RellyFi.git)
cd RellyFi
./gradlew assembleDebug
