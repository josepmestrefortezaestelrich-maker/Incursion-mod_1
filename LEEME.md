# Incursión (Fabric, Minecraft Java 1.20.1)

**AVISO: si el tiempo llega a 0 sin hechizo, la carpeta del mundo se borra de verdad y no se puede recuperar. Prueba con un mundo de usar y tirar.**

## Compilar
- GitHub: sube el contenido de esta carpeta (incluida `.github`) a un repositorio. En Actions, abre la ejecución y descarga el artefacto `incursion-mod`; dentro del zip está el .jar.
- En tu PC: con Java 17 y Gradle 8.8, ejecuta `gradle build`. El .jar queda en `build/libs/`.

## Instalar
Pon `incursion-1.0.0.jar` y Fabric API para 1.20.1 en la carpeta `mods`, con Fabric Loader instalado.

## Comandos
- `/Incursion start` (o en minúsculas): empieza la cuenta de 8 horas.
- `/Incursion tiempo <segundos>`: cambia el tiempo restante, para probar.

## Hechizo
1. Rodea una manzana dorada con 8 troncos para crear el Corazón del Mundo.
2. En los últimos 5 minutos, mata a un aldeano.
3. El mismo jugador se come el Corazón del Mundo.
