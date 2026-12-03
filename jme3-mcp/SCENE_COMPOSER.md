# Cobertura del Scene Composer

Inventario de la revisión `01ad0393` del SDK con los módulos de este proyecto. El catálogo incluye 73 herramientas de escena. La edición de jerarquía se prueba en documentos `.j3o` con raíz `Node`. En documentos con raíz `Geometry` se prueba la edición de la geometría persistente y la protección del nodo auxiliar del editor. Las consultas y las previsualizaciones también dependen de que la escena esté activa.

## Acciones aportadas por módulos

El explorador construye los menús con NetBeans Lookup. La prueba gráfica enumera los proveedores del SDK realmente cargado en el EDT y escribe sus nombres en `regression.log`. Las primitivas también implementan `NewSpatialAction` y el menú las muestra una sola vez. Las cuatro interfaces de registro están en [nodes/actions](../jme3-core/src/com/jme3/gde/core/sceneexplorer/nodes/actions).

| Registro y módulo | Operación original | Cobertura y trabajo pendiente |
| --- | --- | --- |
| NewGeometryAction · core | Box, Sphere, Cylinder, Line, Quad, WireBox, WireSphere | `create_primitive` expone las siete formas, dimensiones, parámetros por tipo, material y color. `ConstructionProbe` verifica las mallas al reabrir y el registro muestra el proveedor WireSphere tras completar las cadenas de su diálogo. |
| NewControlAction · core | RigidBody, Character, MotionEvent, CustomControl | `add_scene_control`, `update_scene_control` y `remove_scene_control` admiten las cuatro familias. El tipo project carga un Control compilado por el proyecto. |
| ToolAction · core | GenerateLODTool, GenerateTangentsTool, OptimizeGeometry, AtlasBatchGeometry | `process_scene` ofrece `lod`, `tangents`, `optimize` y `atlas`. `ProcessingProbe` compara índices, buffers, identidad tras deshacer y colores renderizados después del agrupado. `set_render_properties` selecciona un LOD existente para la sesión. |
| NewSpatialAction · terrain-editor y navmesh-gen | AddTerrainAction, AddSkyboxAction, NewNavMeshWizardAction | `process_scene` ofrece `terrain`, `sky` y `navigation`. El catálogo descubre si el módulo de navegación está activo. La consulta `get_active_terrain` pertenece al Terrain Editor. |
| ToolAction · terrain-editor | RenameTerrainAction, GenerateTerrainEntropiesAction | `renameTerrain` copia los mapas alfa y cambia sus referencias. `entropy` calcula y conserva la caché por parche. `terrainProperties` edita cuadrante, estado del control y multiplicador de distancia. |

## Procesar una selección

`list_scene_processors` informa de los proveedores presentes, módulo, tipo de nodo, operación, opciones y requisitos de edición. Con `id` muestra el menú contextual del objeto. Incluye los controles de las barras y los atajos de cámara registrados. Los proveedores de terceros sin integración aparecen como `requiresAdapter`. Las propiedades y los nodos hijos se consultan mediante `get_property_sheet` con el mismo ID y la ruta de índices que devuelve el explorador.

Ejemplo de argumentos para `process_scene` sobre una geometría seleccionada:

```json
{"id":"<id de get_scene_tree>","operation":"lod","phase":"plan","options":{"method":"PROPORTIONAL","values":[0.4,0.7]}}
```

`plan` calcula el resultado y enumera objetos y archivos afectados. `apply` recalcula y registra una edición en el historial del documento. `cancel` descarta la solicitud. Para volver a abrir el resultado usa `save_scene`. Los destinos de atlas y terreno son prefijos relativos a la carpeta de assets del proyecto. El proceso rechaza colisiones y revierte los archivos nuevos si falla la publicación. Al deshacer una edición exitosa se conservan los assets publicados, que pueden estar referenciados por otras escenas.

| Selección | Operaciones y opciones |
| --- | --- |
| Geometría triangular | `lod` admite reducciones proporcionales o recuentos constantes. Una lista vacía elimina los niveles. `tangents` requiere normales y UV. |
| Nodo con geometría estática | `optimize` agrupa por material. `atlas` acepta tamaño y prefijo de destino opcional. Al omitir el destino incorpora las imágenes al modelo. |
| Nodo padre | `terrain` admite terreno plano, imagen de alturas o colinas con semilla, tamaño total, tamaño de parche, textura y resolución de los mapas alfa. `sky` admite mapa único o seis caras. |
| Nodo con superficie transitable | `navigation` usa el generador del módulo navmesh-gen. El catálogo enumera las opciones de voxelización, transitabilidad, regiones, contornos y polígonos. |
| Terreno existente | `renameTerrain`, `entropy` y `terrainProperties` trabajan sobre el terreno seleccionado. `get_object_properties` expone el estado de los parches, mapas y LOD. |

La prueba dedicada se ejecuta con `jme3-mcp/test/editor/run.ps1 -ProcessingOnly`. Añade `-WithoutNavigation` para comprobar el perfil con el módulo opcional desactivado.

## Editor, visor y menús propios de los objetos

| Superficie nativa | Disponible mediante MCP | Límites y verificación |
| --- | --- | --- |
| Scene Explorer, Node y Spatial | Árbol por ID, selección múltiple, agrupación, copia, corte, pegado entre documentos, renombrado, duplicación, cambio de padre y orden, borrado y transformaciones por lote. | `testScene` y `ConstructionProbe` comprueban selección, jerarquía, orden e historial. El portapapeles de lotes reside en la sesión MCP. |
| Propiedades de Spatial, Geometry y AssetLinkNode | Datos escalares, transformaciones, límites, render, asignación de material, inserción o referencia externa a un modelo del proyecto. | `testGeometryAssets` comprueba la referencia al material, la recarga de un modelo externo y la protección de sus hijos. Se admiten vectores y Savable de proyecto. El procesado de mallas pertenece al hito 12. |
| NewLightPopup | Crear, consultar y editar luces ambientales, direccionales, puntuales y focos. Crear y recalcular sondas. | `testScene` prueba la luz puntual y `testGeometryAssets` verifica mapas de sonda tras la reapertura. Se comprueban también dirección y conos, áreas de sonda esféricas y orientadas con sus gizmos, y luces ambientales. |
| Barra de Scene Composer y cámara | Herramientas de transformación, espacios, rejilla, selección, filtros de picking, ajuste de posición, cursor, orientación y proyección. | `testViewport` verifica cámara, cursor, controles Swing, historial y archivo. `ConstructionProbe` contrasta el movimiento al cursor con el botón nativo, valida deltas bajo un padre rotado y escalado, navegación, encuadre y picking. La previsualización de un delta devuelve las transformaciones que se aplicarían. |
| Barra compartida de Scene Viewer | Captura PNG y seis interruptores de la barra original. | `ConstructionProbe` prueba cada interruptor. `testAcceptance` compara la señal sólida y la vista en modo alambre. |
| Controles y física | Inspección y orden de controles, cuerpo rígido, personaje, trayectoria, fantasma, chasis, formas de colisión y simulación. | `testControls` verifica colisión, historial y persistencia. La regresión también prueba controles de proyecto, mostrar y ocultar trayectorias, reproducción, solapamiento de un fantasma y reapertura de un chasis. La regresión edita cuatro ruedas, comprueba el historial y vuelve a abrir el vehículo con las bibliotecas de esta distribución. |
| AudioNode y ParticleEmitter | Fuente del proyecto, parámetros de reproducción, atenuación, ráfagas y configuración de emisión. | `testMedia` verifica WAV, reproducción, ráfagas, historial y reapertura. La regresión amplía esas comprobaciones a sustitución WAV/OGG, filtros, conos, pérdida del contexto OpenAL, formas de malla, influenciadores, atlas y emisión de ramas. |
| Nodos de animación, capas y articulaciones | Inspección de clips, capas, articulaciones, canales y pistas. Edición de máscaras, anclajes y pistas. | `testAnimation` reproduce dos capas, comprueba la pose y reabre la máscara y el anclaje. En AnimControl extrae fotogramas, inserta pistas nativas, filtra el explorador y verifica el resultado reabierto. |
| Documento y proyecto | Descubrimiento de proyectos, assets y escena activa, creación, apertura, guardado, guardado como, cierre e historial nativo desde MCP. | `ConstructionProbe` alterna proyectos con claves iguales, prueba políticas de cambios pendientes y comprueba archivos y raíces Geometry. |

Las fuentes de las acciones fijas son [SceneComposerTopComponent](../jme3-scenecomposer/src/com/jme3/gde/scenecomposer/SceneComposerTopComponent.java), [SceneViewerTopComponent](../jme3-core/src/com/jme3/gde/core/sceneviewer/SceneViewerTopComponent.java) y los [nodos del explorador](../jme3-core/src/com/jme3/gde/core/sceneexplorer/nodes). Los esquemas y ejemplos de las herramientas están en la [guía del módulo](README.md).

## Aceptación y compatibilidad

La escena de regresión combina jerarquías, materiales, referencias externas, luces, física, audio y partículas. Dentro de ella, `testAcceptance` monta una estación con una señal verde, un cuerpo estático y un altavoz desplazado a un lado. Guarda, cierra, limpia la caché y reabre. A continuación mueve la señal fuera de cámara, deshace y rehace en el editor. Comprueba en el PNG que la señal desaparece, vuelve y desaparece otra vez. El perfil conserva `assets/Scene.j3o`, `signal.png`, `signal-away.png` y el informe.

Con el SDK compilado, JDK 25 en `JAVA_HOME`, ejecutar desde la raíz en PowerShell 7. Cada orden crea su propio perfil.

```powershell
./jme3-mcp/test/editor/run.ps1 -Viewport panel
./jme3-mcp/test/editor/run.ps1 -Viewport canvas -SceneComposerOnly
```

Resultados en Windows 11 amd64, OpenJDK 25.0.5.1, NVIDIA RTX 4070 SUPER y controlador 616.64. La compatibilidad con otros sistemas, GPU y versiones del SDK queda pendiente.

| Visor | Scene Composer | Otros editores |
| --- | --- | --- |
| AWT Panel · OpenGL 3.2 | Pasan la regresión de escena y la comprobación visual en PNG. | Pasan Material Editor y Terrain Editor en la suite completa. |
| LWJGL Canvas · OpenGL 4.6 | Pasan las mismas pruebas con Scene Viewer visible desde el arranque. | La suite completa llega al Material Editor y falla al esperar el verde en la vista previa. Terrain Editor queda sin evaluar en este modo. |

Para reproducir el resultado entre editores con Canvas, omitir `-SceneComposerOnly`. Para repetir solo audio, partículas y animación, añade `-MediaOnly` y comprueba la última línea `PASS MEDIA AND ANIMATION`. La prueba aislada de Scene Composer termina con `PASS SCENE COMPOSER` y la suite completa con `PASS ALL` cuando pasan sus tres editores.

La propiedad nativa Mesh.Id contiene el identificador de vertex array asignado por OpenGL durante la sesión. Se consulta como `vertexArrayId`. La topología editable se configura con `set_render_properties.meshMode`. El motor admite asignar el identificador de OpenGL una sola vez y lo gestiona según el contexto de renderizado.

## Correspondencia de acciones fijas

El cliente obtiene el esquema de cada herramienta en `tools/list`. Las entradas registradas en Lookup llevan el módulo y el contexto en `list_scene_processors`. El menú y las propiedades dependen del tipo de nodo y de si el documento permite cambios.

| Entrada del SDK | Capacidad MCP | Permiso y verificación |
| --- | --- | --- |
| Scene Viewer, NUMPAD1, END, NUMPAD3, PAGE_DOWN, NUMPAD7, HOME, NUMPAD5 | `set_viewport_camera`, vistas frontal, posterior, izquierda, derecha, superior, inferior y proyección | Estado del visor. `testViewport` y catálogo de atajos de NetBeans. |
| Scene Composer, G, R, S, ejes y entrada numérica | `transform_objects`, delta según operación y espacio, con previsualización | Documento editable al aplicar. `ConstructionProbe`. |
| Scene Composer, Mayús+D y X | `duplicate_object` y `delete_object` | Documento editable. `testScene` y `ConstructionProbe`. |
| Seleccionar, mover, rotar, escalar, espacio, mostrar selección y rejilla, filtrar selección y activar ajustes | `set_viewport_options` | Estado del visor. `testViewport`. |
| Llevar objeto al cursor, centrar cursor, llevar cursor a la selección, centrar cámara | `transform_objects`, `set_scene_cursor`, `navigate_viewport` | Mover el objeto requiere edición. `ConstructionProbe`. |
| Luz de cámara, filtros, wireframe, cielo PBR, normales y estadísticas | `set_viewer_display` | Estado del visor. `ConstructionProbe`. |
| Añadir física, iniciar o parar simulación, emitir partículas | `add_scene_control`, `set_physics_preview`, `preview_particles` | Añadir un control edita el documento. `testControls` y `testMedia`. |
| Menús de nodo y geometría para crear, copiar, pegar, cortar, renombrar, eliminar, controles, luces, herramientas y datos de usuario | Herramientas de jerarquía, luces, controles, propiedades y procesamiento en el inventario anterior | Disponibilidad según el nodo y el documento. `ConstructionProbe`, `testControls`, `testGeometryAssets`, `ProcessingProbe`. |
| Scene Explorer, TerrainQuad, TerrainGrid, TerrainLodControl y DistanceLodCalculator | `get_property_sheet` recorre las hojas nativas. `terrainProperties` edita Quadrant, Enabled y Multiplier según el propietario. Max Lod es de lectura. | Lectura en escena activa y escritura en documento editable. `ProcessingProbe`. |

## Mantener un adaptador

Registra el esquema en `ToolCatalog`, el proveedor nativo en `ProcessorRegistry` cuando corresponda y una prueba positiva por el transporte MCP. El inventario de Lookup usa el nombre completo del proveedor. Conserva la lectura y la edición dentro del proyecto del documento activo. Prepara los cálculos costosos en el hilo de trabajo, comprueba la identidad de la escena al publicar y aplica el cambio y su inversa mediante el historial de Scene Composer. Añade al inventario el contexto, los argumentos, el permiso y la prueba de reapertura. La regresión compara los nombres que devuelve `tools/list` con las llamadas que obtuvieron un resultado correcto durante esa ejecución.

## Plan de ampliación

El [plan completo de Scene Composer](../ROADMAP.md#plan-completo-para-scene-composer) recoge los hitos 9–13. El hito 9 cubre las primitivas, los documentos y su historial, la selección, las transformaciones y el visor. Cada entrega debe actualizar este inventario con las operaciones que hayan pasado su prueba. La aceptación final del hito 13 exige reconciliar también las acciones y propiedades que aparezcan al probar otros tipos de objeto o módulos de la revisión.
