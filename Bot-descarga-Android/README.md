# Bot descarga (Android)

Proyecto Android nativo para descargar lotes de enlaces autenticados de Moodle, secuencialmente.

## Plataformas configuradas
- Moodle INSTEC: https://moodle.instec.cu
- EVA UMCC Posgrado: https://eva.umcc.cu/posgrado

## Funciones
- Selector de plataforma y menú ⚙ Configuración de cuenta.
- Credenciales cifradas localmente mediante Android Keystore (AES-GCM).
- Inicio de sesión Moodle siguiendo el flujo del bot Python: GET login/index.php, extraer logintoken, POST username/password/logintoken, comprobar URL/cookie MoodleSession y solicitar opcionalmente token moodle_mobile_app.
- Pegado de varios enlaces, uno por línea, y procesamiento secuencial.
- Descargas reanudables con Range, archivo .part y conservación del parcial ante errores.
- Monitor de velocidad de recepción del dispositivo con TrafficStats: debajo de 80 KB/s pausa el flujo; la reanudación automática espera superar 100 KB/s.
- Restricción a HTTPS y host de la plataforma elegida.

## Abrir y compilar
Abrir esta carpeta en Android Studio (Giraffe o posterior), sincronizar Gradle y ejecutar en Android 8+.

## Limitaciones honestas
- El control 80/100 KB/s se basa en el RX total que Android expone por TrafficStats, no en una lectura de la barra de estado ni exclusivamente en la interfaz móvil. Puede incluir tráfico de otras apps y algunos fabricantes limitan estadísticas.
- Las URLs deben ser enlaces directos de descarga autorizados por la sesión. Los enlaces de páginas HTML, enlaces caducados, redirecciones externas o descargas que requieran flujos JavaScript especiales no son necesariamente descargables como archivo.
- Descargas activas mientras la app está visible. La versión inicial no declara servicio foreground, por lo que Android puede detenerla si el usuario fuerza cierre o el sistema mata el proceso.
- EVA UMCC puede cambiar sus formularios o requerir controles adicionales; la app verifica el resultado y no afirma login correcto si no detecta una sesión Moodle.
- No se suben credenciales a GitHub ni a ningún servidor.
