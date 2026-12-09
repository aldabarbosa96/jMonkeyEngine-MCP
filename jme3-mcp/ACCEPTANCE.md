# Aceptación de Scene Composer

Esta matriz corresponde al SDK `01ad0393`, el módulo `com.jme3.gde.mcp/1` versión `3.10.0.8` y el servidor MCP `r20` (la revisión `OpenIDE-Module-Implementation-Version` del manifest, que también identifican el lanzador y el ZIP de distribución). La plataforma de aceptación es Windows 11 amd64, OpenJDK 25.0.5.1 y NVIDIA GeForce RTX 4070 SUPER con el controlador 616.64. AWT Panel usa OpenGL 3.2 y LWJGL Canvas usa OpenGL 4.6. Linux, macOS y otras GPU quedan sin certificar.

| Prueba reproducible | Criterio |
| --- | --- |
| `run.ps1 -Packaged -Viewport panel` | Instala el contenido de los seis NBM en un clúster aislado, abre el SDK y comprueba al menos una llamada exitosa a cada herramienta publicada, incluidos Material y Terrain Editor. Termina con `PASS ALL`. |
| `run.ps1 -Packaged -Viewport canvas -SceneComposerOnly` | Repite la aceptación del Scene Composer con LWJGL y exige una llamada exitosa a cada herramienta de su catálogo. Termina con `PASS SCENE COMPOSER`. |
| `run.ps1 -Packaged -ReliabilityOnly -OccupiedPort` | Reserva el puerto, espera el diagnóstico del módulo, lo libera y prueba dos clientes concurrentes, reenvío, cambio de documento, cancelación, escala y persistencia. |
| `run.ps1 -Packaged -ReliabilityOnly -ClientAcceptance` | Ejecuta el transporte HTTP con autorización correcta, credencial ausente o incorrecta y origen ajeno. Codex y Claude Code crean un nodo cada uno en una escena de prueba, guardan, cierran, reabren y leen la jerarquía. El SDK comprueba ambos nodos en el modelo de disco. Requiere clientes instalados y autenticados. |
| `run.ps1 -Packaged -ProcessingOnly -WithoutNavigation` | Comprueba la disponibilidad de los 19 proveedores restantes con navmesh-gen desactivado. |
| `run.ps1 -UpdateFrom <ruta-al-NBM-anterior>` | Plugin Manager instala el NBM anterior en un perfil limpio. El editor guarda una caja con el servidor antiguo. Tras actualizar y reiniciar, el cliente comprueba el nuevo contrato y la caja guardada. La prueba desactiva y desinstala el módulo, y comprueba el puerto y el archivo del plugin. |

Ejecuta estos comandos desde `jme3-mcp/test/editor` con PowerShell 7 y `JAVA_HOME` apuntando al JDK. Cada prueba deja su perfil, escenas, capturas y `regression.log` en `jme3-mcp/build/regression/<perfil>`. Si la prueba pasa, borra la copia empaquetada del SDK (`sdk-cluster`, `baseline`), los módulos de prueba compilados y `var/cache`. Si falla, el perfil queda entero. Al empezar, `run.ps1` conserva solo las 10 ejecuciones más recientes (`-KeepRuns <n>` cambia el número). `-KeepRun` deja entera también una ejecución que pasa. El caso de migración usa el puerto 8765, fijo en el primer MVP. El resto obtiene un puerto libre del sistema. Los perfiles de prueba son independientes de los proyectos del usuario.

## Fiabilidad y costes

`ReliabilityProbe` usa dos clientes HTTP independientes. Comprueba que dos peticiones con la misma clave producen un único cambio, que reutilizarla con argumentos distintos falla y que cerrar y reabrir el documento invalida sus IDs. Comprueba la cancelación de la publicación de una sonda durante el cambio de documento y que el visor sigue produciendo imágenes. `ProcessingProbe` verifica la reversión de archivos a mitad de una escritura. Las pruebas de construcción y de la estación de señales combinan acciones del SDK original, llamadas MCP, historial, archivos reabiertos y comparación del visor en PNG.

El ensayo de escala usa 8 y 1.024 geometrías que comparten una malla y un material. Mide desde el cliente MCP, incluyendo transporte y serialización. La columna de páginas incluye la lectura completa de la lista en lotes de hasta 128 hijos. El render mide la espera por una tarea del hilo gráfico y el heap es una muestra de memoria Java utilizada al terminar el guardado. Son mediciones locales por ejecución. La variación de heap refleja también la recolección de basura.

Los presupuestos de regresión por operación son 15 s para abrir, 10 s para leer todas las páginas, 5 s para editar, 10 s para captura o guardado y 3 s para despachar al render. El registro incluye cada valor medido y detiene la prueba si se supera un presupuesto. El presupuesto del heap utilizado en el punto de muestreo es de 2 GiB para esta plataforma y estas escenas.

## Resultados de la entrega

La suite completa pasó las 76 herramientas publicadas en AWT Panel. La suite específica de Scene Composer pasó sus 73 herramientas en LWJGL Canvas. Cada nombre del catálogo recibió al menos una respuesta correcta en el perfil correspondiente. Pasó también el perfil de procesamiento con el módulo de navegación desactivado.

| Visor | Geometrías | Abrir (ms) | Páginas (ms) | Editar (ms) | Captura (ms) | Guardar (ms) | Render (ms) | Heap (MiB) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| AWT Panel | 8 | 87 | 43 | 66 | 82 | 67 | 15 | 225 |
| AWT Panel | 1024 | 67 | 518 | 67 | 81 | 77 | 5 | 297 |
| LWJGL Canvas | 8 | 68 | 60 | 67 | 83 | 65 | 15 | 589 |
| LWJGL Canvas | 1024 | 93 | 531 | 70 | 85 | 71 | 3 | 222 |

Se repitió también la actualización desde el paquete conservado del hito 12, `3.10.0.7`, incluida la recuperación de la escena y la desinstalación.

- El ciclo completo de Plugin Manager pasó desde el MVP reconstruido. El catálogo inicial contenía ocho herramientas y la caja guardada con la versión anterior reapareció en la nueva. Al desinstalar se comprobó la retirada del JAR y la liberación del puerto.
- Codex CLI 0.173.0 y Claude Code 2.1.332 crearon `CodexAcceptance` y `ClaudeAcceptance` respectivamente. Ambos cerraron y reabrieron `Clients.j3o`. El SDK cargó la copia de disco y verificó los dos nodos.
- Cuatro pruebas HTTP pasaron con un token temporal. También se ocupó el puerto durante el arranque, se observó el diagnóstico del SDK, se liberó el puerto y se completó el flujo de edición. La prueba de desconexión cerró una petición HTTP después de admitirla y antes de responder, la repitió desde el segundo cliente y comprobó el número de nodos antes y después de guardar.

## Distribución

`gradlew mcpDistribution` genera en `build/distributions` el ZIP actual con los siete NBM, licencia y guías. El módulo de navegación es opcional. Para iniciar la migración del primer MVP se reconstruyó `3.10.0.0` con las cinco fuentes Java y los metadatos de módulo registrados en su entrega, junto con las dependencias de esa compilación. Se verifican las ocho herramientas del servidor de partida antes de crear la geometría. Es una reconstrucción de las fuentes históricas, no una copia binaria del NBM entregado originalmente.

El inventario de Scene Composer está en [SCENE_COMPOSER.md](SCENE_COMPOSER.md). Los comandos de aceptación, los controles nativos y el alcance de Terrain Editor se recogen en [TERRAIN_EDITOR.md](TERRAIN_EDITOR.md).
