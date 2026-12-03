# jMonkeyEngine SDK MCP

## Base técnica

La referencia inicial es el commit `01ad0393154634b84078eff98af6b9740376848f` del SDK oficial. Esta revisión combina NetBeans Platform 31, jMonkeyEngine 3.10.0-beta2, JDK 25 y Gradle Wrapper 9.2.1. Gradle resuelve el motor, sus extensiones y NetBeans. El harness Ant de NetBeans compila la suite, ensambla los módulos y arranca el IDE.

La suite enumera sus módulos en `nbproject/project.properties`. Cada módulo declara sus dependencias y paquetes públicos en `nbproject/project.xml`, y su identidad y ciclo de vida en `manifest.mf`. Las bibliotecas de ejecución de MCP y del contenedor servlet se empaquetan como extensiones privadas de `jme3-mcp`.

| Componente existente | Punto de integración |
| --- | --- |
| Scene Composer | `SceneApplication.getCurrentSceneRequest()` identifica el editor y proporciona la raíz del documento. El árbol de herramientas y las ayudas visuales del SDK quedan fuera del árbol publicado. |
| Scene Explorer | `JmeNode` permite refrescar el padre afectado después de una edición. |
| Assets | `ProjectAssetManager` proporciona la carpeta del proyecto, las claves relativas y la carga de modelos. |
| Historial | `SceneUndoRedoManager` y `AbstractUndoableSceneEdit` comparten las mismas acciones Deshacer/Rehacer del editor. |
| Persistencia | `AssetData.saveAsset()` delega en el escritor nativo del documento abierto. |
| Visor | Un `SceneProcessor` temporal lee el framebuffer tras el pase GUI y devuelve un PNG al cliente. |

`Installer` gestiona el arranque y cierre del servicio. `LocalServer` configura Tomcat embebido y el transporte servlet Streamable HTTP sin estado del SDK Java MCP 2.2.0. `ToolCatalog` publica los esquemas y traduce los resultados del editor a contenido MCP. Un nuevo editor puede incorporar su propio adaptador junto a `SceneTools` y registrar sus operaciones en ese catálogo.

Los trabajadores HTTP preparan los assets y codifican los PNG. El hilo de render recorre o modifica los `Spatial` y lee el framebuffer. El hilo de eventos Swing identifica el documento, publica cada edición en el historial y refresca Scene Explorer. Antes de aplicar un cambio se comprueba que la petición de escena sigue activa. El identificador de un objeto se mantiene en memoria y se resuelve dentro del árbol activo.

## Hitos y criterios de aceptación

1. **Scene Composer y transporte local.** Integrar las ocho herramientas descritas en la guía del módulo. Comprobar negociación MCP, restricciones de acceso, edición visible, undo/redo, guardado y reapertura de una copia de prueba. Verificar que cambiar o cerrar la escena invalida los objetos que ya no pertenecen a la escena activa.
2. **Compatibilidad y distribución.** Automatizar las pruebas en una sesión gráfica de CI, probar el visor AWT y el canvas LWJGL, distribuir el NBM con sus avisos de licencia y verificar su instalación sobre las versiones concretas del SDK que se declaren compatibles.
3. **Asset Browser y Material Editor.** Extender la consulta a los índices de dependencias del proyecto. Incorporar lectura de parámetros y edición de materiales mediante el documento activo del editor. Verificar una modificación, su reversión y la reapertura del material en el proyecto.
4. **Terrain Editor.** Exponer primero la inspección de capas y terreno. Diseñar cambios acotados con undo/redo y comprobar la persistencia de los recursos asociados antes de habilitar operaciones de pintura o esculpido.
5. **Propuesta upstream.** Acordar con los mantenedores el ciclo de activación, la política de dependencias y la compatibilidad. Presentar cambios pequeños con pruebas reproducibles por editor y documentación de las APIs públicas necesarias.

## Validación inicial en Windows

Se compiló y arrancó primero la suite original con Temurin 25 y OpenGL en una GeForce RTX 4070 SUPER. Después se compiló la suite con el módulo y se generó el NBM. Un cliente MCP ejercitó las ocho herramientas con una escena y un segundo modelo temporales. Las comprobaciones incluyeron el indicador de documento modificado, deshacer y rehacer una transformación desde el gestor nativo, restaurar la posición entre hermanos al deshacer una eliminación, decodificar una captura PNG de 1107 × 701 con contenido visible, guardar y reabrir el documento y rechazar un identificador de la escena anterior. Las pruebas del transporte verificaron también los rechazos HTTP 401 y 403.

El cliente Codex instalado descubrió las ocho herramientas del editor en ejecución mediante Streamable HTTP y token bearer. La comprobación usó configuración temporal del cliente.

## Segundo incremento

El módulo incorpora `get_active_material` y una regresión gráfica repetible de Scene Composer y Material Editor. La consulta del material activo se verificó con una definición integrada de jME y un cambio de color pendiente de guardar. La suite compilada aquí publica el documento Swing del material mediante el Lookup del editor.

## Edición de color validada

El MCP permite cambiar parámetros Color del material activo mediante `set_material_color`. La prueba gráfica comprueba el color renderizado, deshacer y rehacer, guardado inmediato y diferido, y reapertura del archivo. 

## Cobertura de los tres editores

La unidad de cobertura es una operación que el usuario puede completar en el editor. Esta matriz inicia el inventario de la revisión actual del SDK. Para cerrar el inventario, revisar también las acciones contextuales y propiedades aportadas por otros módulos a cada editor.

| Editor | Disponible por MCP | Siguientes operaciones y prueba de aceptación |
| --- | --- | --- |
| Scene Composer | Inspeccionar árbol, selección y assets, seleccionar, crear grupos y primitivas, incorporar modelos, duplicar, cambiar de padre y ordenar hermanos, transformar, renombrar, gestionar datos escalares, geometrías, materiales vinculados, modelos referenciados, luces directas, sondas, cámara, visor, controles de movimiento, simulación física, fuentes WAV/OGG, emisores de partículas, clips y capas de AnimComposer, anclajes de SkinningControl y canales y pistas de AnimControl, procesar mallas y atlas, generar terrenos, cielos y navegación, eliminar, capturar y guardar. | Aceptación cerrada en la plataforma documentada. Véase el [inventario por acción y prueba](jme3-mcp/SCENE_COMPOSER.md). |
| Material Editor | Inspeccionar y editar colores y escalares. Buscar, crear, abrir, guardar, copiar y cerrar documentos; renombrar el material, migrar la definición y restablecer parámetros. | Mapas, vectores, siete estados de render y captura de la miniatura nativa. Edición del texto, lotes atómicos, historial y concurrencia incorporados en el hito 5. Véase la [matriz del Material Editor](jme3-mcp/MATERIAL_EDITOR.md). |
| Terrain Editor | Crear, abrir y guardar terrenos, inspeccionar alturas y capas, esculpir, pintar, renombrar, añadir cielos y configurar el nivel de detalle desde el editor nativo. | Aceptación final completada en r18 para Windows 11 y JDK 25. Véase la [matriz del Terrain Editor](jme3-mcp/TERRAIN_EDITOR.md). |

Para declarar cobertura completa, registrar por operación la acción o API original, su herramienta MCP, los tipos de documento admitidos y la prueba reproducible. Una consulta debe preservar el documento. Una escritura debe verificar el resultado visible, el historial y la persistencia de todos los assets afectados. Mantener por separado los resultados de compatibilidad por versión del SDK, sistema y visor.
### Plan completo para Scene Composer

**13 hitos definidos para la revisión `01ad0393` del SDK. Los 13 hitos están entregados para Windows 11 amd64, OpenJDK 25.0.5.1 y los dos visores de la matriz.** La numeración fija el alcance del proyecto para esta revisión. Los ocho primeros forman la base funcional. El alcance de referencia incluye Scene Composer, Scene Explorer, las funciones del visor compartido que afectan a la escena y las acciones que los módulos distribuidos aportan a esos menús. Por ello, crear un terreno desde el menú de escena entra en este plan. Pintar sus capas en Terrain Editor pertenece al plan de ese editor. Los plugins instalados posteriormente entran por el mecanismo de descubrimiento y compatibilidad del hito 12.

| Hito | Alcance | Estado |
| --- | --- | --- |
| 1 | MVP de escena, assets, transformaciones, captura y persistencia | Entregado |
| 2 | Selección, agrupación, duplicación y jerarquía | Entregado |
| 3 | Nombre, datos de usuario escalares y luces ambientales, direccionales, puntuales y focos | Entregado |
| 4 | Cámara, cursor, rejilla, ajustes de transformación y selección del visor | Entregado |
| 5 | Propiedades restantes de objetos y geometrías, materiales vinculados, restricciones de modelos referenciados y sondas de luz | Entregado |
| 6 | Controles de escena y operaciones de física | Entregado |
| 7 | Audio y emisores de partículas | Entregado |
| 8 | Inventario final de acciones aportadas por módulos, compatibilidad del visor y aceptación con una escena representativa | Entregado |
| 9 | Construcción y manejo de escenas, documentos, historial, lotes y visor | Entregado |
| 10 | Objetos, luces y física | Entregado |
| 11 | Audio, partículas y animación | Entregado |
| 12 | Herramientas de procesamiento y módulos del SDK | Entregado |
| 13 | Fiabilidad, distribución y aceptación final | Entregado |

#### Bloques de ampliación y pruebas de cierre

El orden propuesto empieza por construir escenas, continúa con los objetos especializados y termina con integración y aceptación. Cada uno de los cinco bloques se cierra cuando pasa todas sus pruebas. Desde el hito 9, cada entrega amplía la matriz de operaciones del [inventario del editor](jme3-mcp/SCENE_COMPOSER.md) y ejecuta las pruebas que le corresponden. Los criterios de calidad del final de esta sección se aplican desde la primera entrega.


##### Hito 9. Construcción y manejo de escenas

Las operaciones se publican en el módulo MCP. La prueba [ConstructionProbe](jme3-mcp/test/editor/ConstructionProbe.java) combina dos proyectos de NetBeans, edición manual y por MCP, archivos reabiertos y operaciones del visor. La suite conserva una captura adicional en modo alambre para contrastarla con la señal sólida.

| Trabajo incluido | Prueba de cierre |
| --- | --- |
| **Primitivas completas.** Caja, esfera, cilindro, línea, quad, caja de alambre y esfera de alambre. Exponer los parámetros de cada diálogo nativo y los comunes de nombre, definición de material y color. Resolver el fallo de inicialización de WireSphere registrado en el inventario. | Crear las siete en un padre transformado, comprobar clase de malla, dimensiones, orientación, teselación donde proceda, material, límites y reapertura. Probar parámetros inválidos y conservar las llamadas anteriores a `create_primitive`. |
| **Documentos, proyecto y assets.** Descubrir proyectos, documentos y assets utilizables, crear, abrir, activar, guardar, guardar como y cerrar escenas mediante los servicios del SDK. Identificar proyecto, documento, raíz y cambios pendientes. Tratar raíces Node, Geometry y documentos de solo lectura según su comportamiento original. | Alternar dos proyectos con claves de asset iguales. Probar guardar, descartar y cancelar al cerrar, colisiones de destino, referencias relativas e IDs caducados. Verificar qué archivo cambió en disco. |
| **Historial y coordinación con el usuario.** Consultar disponibilidad y descripción, deshacer y rehacer el cambio nativo correcto, agrupar operaciones compuestas y detectar cambios de documento durante una petición. | Intercalar ediciones manuales y MCP en dos documentos. Verificar orden, selección, estado modificado, rama de rehacer y resultado de una operación rechazada. |
| **Selección, jerarquía y portapapeles.** Selección múltiple, ampliar, reducir y vaciar selección, duplicar, copiar, cortar, pegar, ordenar y mover lotes dentro de una escena o entre documentos compatibles. | Ejercitar hermanos homónimos, selección mixta de ascendiente y descendiente, ciclos, contenido enlazado y restauración del orden al deshacer. Contrastar árbol, selección del explorador y visor. |
| **Transformaciones y manipulación en el visor.** Obtener el objeto bajo un punto del visor, mover, rotar y escalar con restricciones de eje o plano, espacios local, global y de cámara, ajuste a rejilla y escena, foco y cursor. Incluir operaciones compuestas de la barra y los atajos. | Comparar el resultado con el manipulador original bajo padres rotados y escalados. Probar selección múltiple, ortográfica, perspectiva, punto sin impacto y cancelación del gesto. |
| **Cámara, superposiciones y diagnóstico.** Navegación, encuadre y vistas nativas, luz de cámara, alambre, normales, estadísticas, cielo PBR, selección visible, filtros del visor y captura. Distinguir las propiedades del visor de las cámaras o luces guardadas en la escena. | Leer el estado antes y después, mover la cámara, activar cada opción y verificar barra y fotograma donde sea observable. Cambiar de escena y comprobar archivo, historial y comportamiento nativo de la sesión. |

##### Hito 10. Objetos, luces y física

**Estado: cerrado en la distribución probada.** Scene Composer expone las hojas del explorador, los vínculos a modelos y materiales, las áreas de sonda, los controles de proyecto, las trayectorias, los volúmenes fantasma y el vehículo con ruedas. La regresión incluye cambios de documento durante el horneado y reparación de referencias a assets movidos.

La prueba de vehículos crea cuatro ruedas, edita y retira una intermedia, recorre el historial, comprueba las cuatro ruedas en Bullet y vuelve a abrir el documento. La prueba de BitmapText recupera el texto, el color y la geometría de los glifos tras guardar y reabrir. Los datos personalizados incluyen una propiedad anidada del proyecto, vectores, color y un BoundingBox del motor. El esquema publica las propiedades compatibles de cada clase.

La compilación completa y los paquetes NBM pasaron con JDK 25 en Windows. La regresión completa pasó con AWT Panel y la de Scene Composer con LWJGL Canvas. Un proceso Java independiente del SDK guardó y volvió a cargar una escena con BitmapText y una rueda usando las bibliotecas corregidas. Para reproducir la carga en un juego externo, véase la [guía de instalación y compatibilidad](jme3-mcp/README.md#escenas-con-ruedas-o-bitmaptext).

| Trabajo incluido | Prueba de cierre |
| --- | --- |
| **Propiedades y nodos especializados.** Inventariar las hojas de propiedades por tipo, sus valores efectivos y locales, enumeraciones, unidades y modos de solo lectura. Cubrir Spatial, Node, Geometry, Mesh, BitmapText, Picture, nodos auxiliares y todos los tipos de datos de usuario que admite el editor. | Comparar la hoja nativa con el esquema MCP en una escena por tipo. Verificar lectura, edición compatible, eliminación, tipos complejos, valores límite y persistencia. Asignar las hojas especializadas restantes a las tareas correspondientes de los hitos 10–12. |
| **Referencias de modelos y materiales.** Incorporar o enlazar assets según las acciones del SDK, inspeccionar referencia frente a instancia, resolver y actualizar vínculos, gestionar material asignado o embebido y dependencias de proyecto. | Reabrir tras modificar, mover o perder una dependencia. Verificar referencias compartidas, ciclos, hijos protegidos, recuperación y efectos en otras instancias. La edición interna del archivo de material corresponde a Material Editor. |
| **Luces y sondas.** Completar propiedades por tipo, gizmos y operaciones de creación, retirada y regeneración, incluidos estado, área y parámetros disponibles de la sonda. | Una prueba por luz ambiental, direccional, puntual, foco y sonda. Comparar alcance, color, dirección, conos y mapas aplicables con la escena reabierta. Probar cambio de escena durante el horneado. |
| **Controles, trayectorias y extensiones de proyecto.** Arranque y parada nativos por objeto o rama, orden, activación, control personalizado del asistente, MotionEvent, puntos y visualización de trayectoria. | Adjuntar un control de proyecto, inspeccionarlo, editar las propiedades admitidas y probar ausencia de su clase. Mostrar y ocultar la trayectoria, reproducirla, reordenar controles y comprobar la reapertura. |
| **Física, vehículos y ruedas.** Completar propiedades y acciones de cuerpos, personajes, volúmenes fantasma, vehículos, ruedas y formas de colisión que exponga el explorador. Respetar qué cambios pertenecen a la simulación. | Probar cuerpo estático y dinámico, personaje, solapamiento y vehículo con ruedas en reposo y simulando. Contrastar propiedades, escena, colisiones e historial tras parar y reabrir. |

##### Hito 11. Audio, partículas y animación

**Estado: cerrado en Windows 11 con JDK 25.** La suite completa del SDK pasó con AWT Panel y la regresión de Scene Composer pasó con LWJGL Canvas. Los cinco NBM contienen los módulos probados. El NBM de bibliotecas incluye las copias verificadas de jme3-core y Minie.

La prueba del hito sustituye una fuente WAV mono durante la reproducción, recupera el clip con deshacer, asigna OGG estéreo a un nodo vacío y reabre ambos con sus ajustes. Para reproducir la pérdida de salida ejecuta el reinicio del propio contexto OpenAL y verifica que el canal queda libre, que la fuente vuelve a reproducirse y que cerrar el documento la detiene.

La prueba visual compara los píxeles de la ráfaga antes y después de emitir una rama. Reabre formas de malla, material, atlas e influenciadores nativos y de proyecto. En animación moderna comprueba el movimiento de una articulación, la recuperación de la pose, el orden de las capas y la persistencia del anclaje y la máscara. En animación heredada extrae fotogramas, edita y retira pistas, recorre el historial, comprueba los efectos y el sonido por canal y vuelve a abrir el modelo. Un proceso Java independiente cargó la escena escrita por Scene Composer con las bibliotecas de la distribución.

| Trabajo incluido | Prueba de cierre |
| --- | --- |
| **Audio completo.** Selección y sustitución del clip, propiedades posicionales y direccionales, conos, distancias, velocidad, desplazamiento temporal, filtros secos y de reverberación, reproducción y liberación de fuentes. | Probar WAV y OGG, mono y estéreo, sustitución y vuelta al clip anterior. Verificar filtros serializados, cambios durante reproducción y limpieza al cerrar, retirar el nodo o perder la salida. |
| **Partículas completas.** Geometría y forma de emisión, influenciadores y propiedades concretas, velocidad, orientación, rotación, espacio, tamaños, colores, atlas, material y emisión recursiva. | Comparar hojas de dos emisores con formas e influenciadores distintos. Emitir una rama, inspeccionar el fotograma y reabrir. Comprobar que la ráfaga conserva intacto el historial. |
| **Animación moderna y esqueletos.** AnimComposer, clips, capas, reproducción y parada, SkinningControl, articulaciones, máscaras y nodos de anclaje. | En un modelo animado con dos capas, aplicar una máscara, reproducir clips, comprobar pose y anclaje, detener y verificar qué elementos se conservan al guardar. |
| **Animación heredada.** AnimControl, canales y parámetros de reproducción, pistas y su visibilidad, extracción de subanimación y asistentes de pistas de audio y efectos. | Usar un asset heredado, extraer un intervalo, insertar pistas, reproducir y comparar tiempos, efectos y referencias tras reabrir. Comprobar que sigue siendo editable en el SDK. |

##### Hito 12. Herramientas de procesamiento y módulos del SDK

**Cerrado en Windows 11 con OpenJDK 25.0.5.1.** La suite de los tres editores en AWT Panel terminó con `PASS ALL`, la regresión de Scene Composer en LWJGL Canvas con `PASS SCENE COMPOSER` y la ejecución sin navmesh-gen con `PASS PROCESSING`. El inventario verificó 20 proveedores con navegación y 19 en el perfil reducido. Se compararon por SHA-256 los módulos de los seis NBM con el clúster probado, incluidas las bibliotecas modificadas jme3-core, jme3-terrain y Minie.

`list_scene_processors` descubre los proveedores instalados y muestra el menú del objeto, las barras y los atajos. `process_scene` expone diez operaciones con preparación, aplicación e historial nativo. La [guía del editor](jme3-mcp/SCENE_COMPOSER.md#procesar-una-selección) detalla parámetros, destinos y permisos.

La [prueba gráfica del hito](jme3-mcp/test/editor/ProcessingProbe.java) prepara dos geometrías que comparten malla, compara el aspecto antes y después del atlas en el visor y reabre el archivo guardado. Para el terreno compara todas las muestras de altura, mapas alfa y entropías. Comprueba los dos tipos de cielo, las propiedades del terreno en mosaico y los límites de la malla navegable sobre geometría mixta. El ensayo de fallo interrumpe la publicación del segundo archivo y comprueba el estado de ambos destinos.

| Trabajo incluido | Prueba de cierre |
| --- | --- |
| **Mallas, tangentes y niveles de detalle.** Parámetros y resultados de GenerateLODTool, GenerateTangentsTool y propiedades de malla asociadas. | Comparar índices, atributos y número de triángulos por nivel antes y después, incluidos modelos con mallas compartidas. Verificar geometría inválida, deshacer cuando proceda y el modelo guardado. |
| **Optimización, agrupación y atlas.** Exponer las opciones y destinos de OptimizeGeometry y AtlasBatchGeometry. Identificar de antemano los objetos y archivos que se reemplazarán. | Ejecutar sobre materiales y texturas múltiples. Comparar mallas, UV, materiales, aspecto y archivos resultantes. Probar colisión de nombres y fallo a mitad de escritura, verificando el estado de cada archivo. |
| **Acciones de terreno, cielo y navegación dentro de Scene Composer.** Crear terreno, skybox y navmesh, renombrar terreno con sus texturas y generar entropías. Completar las propiedades de TerrainQuad, TerrainGrid, TerrainLodControl y calculadores expuestas en Scene Explorer. | Probar cada asistente sobre assets de proyecto, con finalización y cancelación. Reabrir y comprobar alturas, mapas, texturas, referencias y malla navegable según la operación. Verificar coherencia después de un fallo. |
| **Paridad por acción y extensibilidad.** Contrastar menús, atajos, barras, propiedades, nodos, asistentes y proveedores NetBeans cargados con el código de la revisión. Para cada entrada registrar módulo, contexto, capacidad MCP, esquema, permisos de edición y prueba. Descubrir extensiones adicionales y declarar qué adaptador requieren. | Ejecutar la comparación con todos los módulos distribuidos y con uno opcional ausente. Toda acción nativa de la revisión tiene un resultado verificable; una acción sin implementar o un proveedor distribuido que falla bloquea el cierre. Una acción nueva detectada vuelve al hito funcional correspondiente. |

##### Hito 13. Fiabilidad, distribución y aceptación final

**Cerrado para la matriz de Windows 11.** Pasaron la suite completa en AWT Panel, Scene Composer en LWJGL Canvas, la ausencia del módulo opcional, los clientes Codex y Claude Code y la migración desde las fuentes históricas del MVP y desde el NBM del hito 12. Se validaron la cancelación, la recuperación tras pérdida de conexión y la desinstalación. Los tiempos, los límites del ensayo y la procedencia del MVP están en el [informe de aceptación](jme3-mcp/ACCEPTANCE.md).

| Trabajo incluido | Prueba de cierre |
| --- | --- |
| **Hilos, concurrencia y recuperación.** Integrar EDT, hilo de render, carga de assets y tareas largas. Gestionar progreso, cancelación cuando sea posible, peticiones simultáneas, reintentos, cierres y desconexiones sin duplicar escrituras. | Con dos clientes y un usuario, cambiar de documento mientras se calcula una sonda o se generan assets. Inducir fallos parciales y comprobar ausencia de bloqueos, edición del documento correcto y estado final explícito. |
| **Contrato MCP y acceso local.** Estabilizar esquemas, unidades, resultados, errores, IDs y paginación para escenas grandes. Verificar loopback, token, origen, ámbito del proyecto y tratamiento de destinos externos, rutas y escrituras destructivas. | Probar clientes autorizados, credenciales incorrectas, solicitudes caducadas, rutas fuera del proyecto y entradas incompatibles. Comprobar respuestas accionables, ausencia de mutaciones en rechazos y compatibilidad de las herramientas existentes. |
| **Escala y compatibilidad.** Medir latencia del agente, respuesta del visor, memoria y coste de carga, edición, captura y guardado. Fijar presupuestos medidos y publicar la matriz por SDK, JDK, sistema, GPU y visor. | Usar escenas pequeña, grande y con recursos compartidos. Repetir aperturas y cierres, probar AWT Panel y LWJGL Canvas, y ejecutar en cada plataforma que se anuncie como soportada. Registrar versiones, medidas y combinaciones pendientes. |
| **Distribución y operación.** Empaquetado NBM y dependencias, instalación limpia, actualización desde el MVP, desinstalación, diagnóstico y ejemplos reproducibles para Codex y Claude Code. Documentar convenciones para añadir adaptadores y mantener la matriz. | Instalar los artefactos publicados para prueba en un perfil limpio. Conectar cada cliente por Streamable HTTP, editar, guardar y reabrir. Verificar actualización, desinstalación y recuperación ante puerto ocupado, token incorrecto o módulo ausente. |
| **Aceptación final y cierre.** Reconciliar cada operación de la matriz con sus pruebas. Ejecutar flujos completos de montaje de escena, iluminación, animación, física, audio, efectos y generación de assets desde el agente y el SDK original. | En una instalación limpia, alternar edición manual y MCP, deshacer, rehacer, cerrar, reabrir y comparar escena, imágenes y archivos. Publicar matriz y resultados reproducibles. Cualquier hueco funcional dentro del alcance mantiene abierto este hito. |

#### Cuándo se considera completo

- **Cobertura.** Se contabilizan operaciones y propiedades nativas por contexto y tipo de documento. Cada fila tiene una fuente del SDK, un hito responsable, una herramienta o secuencia MCP documentada y una prueba. Una propiedad de solo lectura se cierra con su consulta y el rechazo de escritura. Una operación deshabilitada debe explicar la condición que la habilita. Un fallo conocido dentro del alcance sigue pendiente.
- **Corrección.** Una consulta preserva archivo e historial. Una edición persistente se ve en el editor, respeta las reglas nativas de deshacer/rehacer y sobrevive a guardar y reabrir. Una operación de sesión prueba su efecto y su limpieza. Si una acción nativa escribe archivos sin deshacer, el contrato informa de ese efecto antes de ejecutarla y la prueba comprueba los archivos y la recuperación ante fallo.
- **Entrega profesional.** La instalación reproducible, los permisos locales, la respuesta del visor bajo carga y la matriz de compatibilidad tienen evidencia verificable. Los informes distinguen aprobado, fallido y sin probar. El número de herramientas o de hitos cerrados sirve para seguir el trabajo; la decisión final se toma con la matriz de operaciones.

En el tercer hito las operaciones se dirigen por ID, incluso entre hermanos homónimos. La prueba comprueba renombrado, metadatos de 64 bits, edición de luz con deshacer/rehacer y reapertura de la escena. La edición de metadatos personalizados y la generación de sondas requieren flujos específicos.

En el cuarto hito se comprueban la cámara real del motor, la barra Swing, el cursor bajo un padre transformado y la integridad del archivo de escena. Las operaciones de visor son de sesión y no añaden pasos al historial de la escena.

En el quinto hito se verifican un LOD existente, los parámetros de render, la asignación de un .j3m, la recarga de un modelo externo modificado y la generación y regeneración de los mapas de una sonda con el SDK. La prueba guarda y vuelve a abrir el .j3o, comprueba los mapas y las referencias, y rechaza escrituras sobre el contenido externo.

En el sexto hito el MCP inspecciona la lista ordenada de controles y edita cuerpos rígidos, personajes y trayectorias. La regresión deja caer un cuerpo dinámico sobre un suelo estático con la simulación del SDK, comprueba los controles al reabrir el archivo y verifica que deshacer una eliminación restaura el índice original. El inventario final recogerá los controles personalizados o de otros módulos que requieran editores específicos.

En el séptimo hito se crean y configuran fuentes de audio y emisores en el Scene Composer. La regresión abre un WAV mono, verifica los estados de reproducción del motor, emite y limpia una ráfaga, deshace y rehace los ajustes del emisor y comprueba los datos guardados al reabrir el `.j3o`.

El octavo hito cierra el bloque inicial de Scene Composer. La estación de prueba se guarda y reabre en el SDK, y la captura del visor verifica el resultado de deshacer y rehacer en AWT Panel y LWJGL Canvas. El [inventario de cobertura](jme3-mcp/SCENE_COMPOSER.md) recoge los proveedores de acciones, las operaciones pendientes y la matriz de compatibilidad. El fallo de la miniatura de Material Editor en Canvas se aborda en el hito 4 de ese editor.

## Referencias

- [Repositorio del SDK](https://github.com/jMonkeyEngine/sdk/tree/01ad0393154634b84078eff98af6b9740376848f)
- [SDK Java oficial de MCP](https://github.com/modelcontextprotocol/java-sdk)
- [Instalación, conexión y prueba del módulo](jme3-mcp/README.md)

## Material Editor · cobertura del documento .j3m

El punto de partida eran dos herramientas. `get_active_material` lee la identidad, definición, estado de modificación y parámetros resueltos del documento enfocado, incluidos cambios pendientes. `set_material_color` modifica colores RGBA declarados por la definición y utiliza el historial y modo de guardado nativos. `assign_material` en Scene Composer actúa sobre la geometría. El editor de definiciones y grafos de shaders tiene su propio documento `.j3md` y requiere un inventario independiente.

| Hito | Alcance | Criterio de aceptación |
| --- | --- | --- |
| 1. Parámetros escalares | Incorporar `set_material_scalar` para Boolean, Int y Float. Reutilizar la edición de documento de los colores. | En Unshaded y Lighting, modificar valores, rechazar tipos y rangos inválidos, conservar comentarios, verificar deshacer/rehacer, ambos modos de guardado y reapertura. |
| 2. Documentos y definición | Descubrir, abrir, crear, guardar, guardar como y cerrar materiales de proyecto. Editar el nombre, cambiar la definición, distinguir valores explícitos de predeterminados y restablecer parámetros. | Dos documentos simultáneos, cambios pendientes, cambio de definición con parámetros incompatibles y recuperación desde disco. |
| 3. Texturas y parámetros compuestos | Asignar o retirar recursos del proyecto, gestionar las opciones de textura que admite el editor y editar los tipos compuestos que aceptan el editor de texto y el cargador J3M. Inventariar por tipo la persistencia real. | Material PBR con mapas y vectores, recurso ausente, ruta inválida, reversión y reapertura sin pérdida de referencias. |
| 4. Estado de render y vista previa | Wireframe, DepthWrite, DepthTest, ColorWrite, FaceCull, Blend y PolyOffset. Controlar caja, esfera, plano, tetera, entorno PBR, animación y captura del propio panel. | Confirmar cada estado en el archivo y contrastar imágenes del panel en AWT y Canvas, incluidos errores de shaders. |
| 5. Flujo profesional y aceptación | Integrar cambios desde la vista de texto, edición por lotes, historial, operaciones de assets auxiliares aplicables, concurrencia, errores y distribución. | Dos clientes, materiales compartidos entre escenas, borradores concurrentes, fallo parcial, actualización del módulo y matriz de cobertura verificable por acción nativa. |

El inventario se basa en `MaterialEditorTopComponent`, `EditableMaterialFile`, `WidgetFactory`, `MaterialPreviewWidget` y `MaterialPreviewRenderer`. Las pruebas del primer hito se ejecutan con `jme3-mcp/test/editor/run.ps1 -MaterialOnly -Viewport panel` o `-Viewport canvas` en PowerShell 7 con JDK 25.

**Resultado del hito 1.** En Windows 11 y JDK 25, los escalares pasaron con AWT Panel y LWJGL Canvas. En ambos se comprobaron el búfer del editor, la conservación de comentarios, el rechazo de entradas incompatibles, el historial nativo y la reapertura del archivo. AWT también pasó la regresión visual rojo/verde. En la versión del hito 1, la misma regresión de Canvas fallaba al esperar la miniatura verde, aunque la consulta del documento devuelve el verde correcto. El hito 4 retoma esta incidencia.

**Hito 2 · documentos y definiciones.** El MCP incorpora nueve operaciones y publica el valor predeterminado y la presencia de una asignación explícita de cada parámetro. Guardar como abre una copia del borrador y deja el original abierto. Un cambio de definición conserva los parámetros compatibles, informa de los incompatibles y permite descartarlos explícitamente en una sola edición reversible. El cierre de un borrador requiere elegir guardar o descartar. La prueba `run.ps1 -MaterialDocumentsOnly` verifica las dos pestañas, las tres políticas de cierre, el rechazo de sobrescrituras, el cambio de definición, los valores predeterminados y la reapertura desde disco. El siguiente hito corresponde a texturas y parámetros compuestos.

**Hito 3 · texturas y parámetros compuestos.** `list_material_textures` consulta el índice del proyecto. `set_material_texture` asigna la imagen y las opciones de muestreo. `reset_material_parameter` retira el mapa. `set_material_vector` escribe vectores de dos, tres o cuatro componentes. El cargador usado por este SDK, `J3MLoader.readValue`, acepta esos tres literales vectoriales; rechaza literales de matrices y arrays numéricos. Un parámetro Color se declara por separado en el .j3md y conserva su operación RGBA.

| Tipo de recurso | Persistencia y alcance |
| --- | --- |
| Texture2D | Mapas de color, normales y mapa empaquetado. Clave de proyecto, Flip, repetición global o por eje, filtros Min y Mag. |
| TextureCubeMap y Texture3D | Requieren que el cargador decodifique un cubo o volumen real. La prueba usa un DDS de seis caras y otro de dos cortes. |
| TextureArray | El .j3md permite declarar el parámetro. La herramienta exige que el cargador entregue una textura array. El procesador estándar de imágenes de esta versión devuelve una textura 2D para un PNG y la asignación se rechaza. |
| Vector2, Vector3 y Vector4 | Persisten en texto con su aridad declarada, admiten componentes negativos y comparten el historial del documento. |

Prueba reproducible con `run.ps1 -MaterialMapsOnly -Viewport panel` o `-Viewport canvas`. Se crea `Materials/Enamel.j3m` con PBRLighting y tres mapas de proyecto, se comprueban las opciones tras reabrir, la reversión de la retirada de un mapa, la recuperación de una referencia ausente y la convivencia con el control visual de inversión.

**Hito 4 · estado de render y vista previa.** El MCP edita los siete campos de `AdditionalRenderState` en la pestaña activa y agrupa cada llamada en una edición del historial. Los controles de forma, iluminación PBR y animación actúan sobre la miniatura del editor. La captura entrega el fotograma correspondiente al material y a los controles seleccionados. AWT Panel utiliza el renderizador del SDK. En LWJGL Canvas las pestañas de material comparten un contexto OpenGL auxiliar para seguir produciendo la miniatura cuando el visor principal está oculto.

La regresión `jme3-mcp/test/editor/run.ps1 -Packaged -MaterialOnly -Viewport panel` (o `-Viewport canvas`) comprueba los siete campos tras reabrir el archivo, deshacer/rehacer, cuatro siluetas distintas, el cambio de píxeles por iluminación PBR y animación, y la recuperación ante archivos de shader ausentes y GLSL inválido.

**Aceptación de r12.** El paquete pasó la regresión completa del Material Editor en Windows 11 con JDK 25. Ambos perfiles terminaron con `PASS MATERIAL EDITOR` y código de salida 0. La miniatura cambió de rojo a verde al editar el material en Canvas y volvió al color anterior al deshacer.

**Hito 5 · flujo profesional y aceptación del editor .j3m.** La revisión pertenece a la pestaña y protege la edición, incluso si se deshace hasta recuperar exactamente el texto inicial. El cliente puede leer y reparar borradores incompletos, aplicar lotes con una sola entrada de historial, deshacer o rehacer escritura manual y cambios del agente, elegir vista y modo de guardado, y guardar un PNG auxiliar en una carpeta del proyecto. El guardado del material invalida la copia en caché de esa clave para que las escenas que vuelvan a cargar el recurso reciban los cambios.

La [matriz de cobertura](jme3-mcp/MATERIAL_EDITOR.md) relaciona acciones, herramientas y pruebas. La aceptación usa dos clientes MCP, dos archivos de escena con un material compartido y dos perfiles gráficos del SDK. La migración parte del ZIP r12 e instala las nuevas versiones del MCP y del módulo nativo de materiales con el actualizador de NetBeans.

**Cierre de los cinco hitos del Material Editor.** El paquete r13 pasó la regresión del Material Editor en Windows 11 y JDK 25 con AWT Panel y LWJGL Canvas. Ambas ejecuciones concluyeron con `PASS MATERIAL EDITOR`. La actualización desde r12 mediante NetBeans preservó la escena y el material guardados, permitió editar el material con el nuevo MCP y concluyó con `PASS DISTRIBUTION`. Las tres ejecuciones terminaron con código 0.

## Terrain Editor

Los cinco hitos cubren apertura e inspección, escultura, capas y pintura, ciclo del documento y aceptación final. La [matriz del Terrain Editor](jme3-mcp/TERRAIN_EDITOR.md) detalla las herramientas actuales, los límites y los criterios de aceptación de cada bloque.

**Hito 1 completado en r14.** En Windows 11 con JDK 25, los perfiles empaquetados AWT Panel y LWJGL Canvas terminaron con PASS TERRAIN EDITOR y código 0. La prueba abrió por MCP un documento con dos terrenos homónimos, identificó el primero por su ruta en la jerarquía, verificó alturas y capas y conservó el archivo y los cambios pendientes durante las operaciones rechazadas. Los hitos 2 a 5 quedan pendientes.

**Hito 2 completado en r15.** El MCP aplica los seis pinceles de escultura en TerrainQuad y registra cada trazo como una edición nativa. El paquete pasó la prueba en Windows 11 con JDK 25.0.5.1, AWT Panel y LWJGL Canvas (PASS TERRAIN EDITOR, salida 0). En ocho casos de escultura se compararon los 289 vértices antes y después de deshacer, rehacer y reabrir el documento guardado. Dos trazos consecutivos sobre los bordes verificaron el orden del historial y que una llamada sin efecto conserva la posibilidad de rehacer. El siguiente hito es el 3, capas y pintura.

**Hito 3 completado en r16.** El Terrain Editor permite gestionar y seleccionar las doce capas de TerrainLighting, asignar difusas y normales, ajustar escala, brillo y proyección, pintar y borrar por canal, deshacer y rehacer cada trazo y guardar el documento con sus PNG. La regresión del paquete pasó en Windows 11 con JDK 25.0.5.1 tanto en AWT Panel como en LWJGL Canvas (PASS TERRAIN EDITOR, salida 0). Se verificaron los doce canales de los tres mapas píxel por píxel, la orientación al reabrir, el guardado nativo tras un fallo recuperable y el renderizado de normales en las ranuras 9 a 11. El siguiente hito es el 4, creación y gestión de documentos de terreno.

**Hito 4 completado en r17.** El MCP crea documentos planos, con colinas reproducibles o a partir de una imagen de alturas. Permite cerrar guardando o descartando, renombrar con los mapas de mezcla, añadir cielos y configurar el nivel de detalle y la entropía. La regresión de los cuatro hitos terminó con `PASS TERRAIN EDITOR` y código 0 en AWT Panel y LWJGL Canvas sobre Windows 11 y JDK 25.0.5.1. La prueba comparó alturas al reabrir, comprobó los PNG tras pintar, guardar y rehacer un renombrado, y verificó el cielo guardado desde Scene Composer. Los siete módulos del ZIP coincidieron por SHA-256 con los probados. El cierre del editor se recoge en el hito 5.

**Hito 5 completado en r18.** `PASS TERRAIN ACCEPTANCE` en AWT Panel y LWJGL Canvas con Windows 11 y JDK 25.0.5.1. En ambos visores Codex y Claude Code editaron y guardaron un terreno de 513 × 513; el SDK reabrió el documento y comprobó las alturas 11 y 17 en sus respectivas coordenadas. Dos clientes concurrentes con el mismo identificador generaron un solo trazo deshacible. Se verificaron también la recuperación del guardado de pintura, la elevación del segundo marcador de pendiente y el renderizado de los marcadores al cambiar de editor. La actualización real desde el ZIP r17 conservó el terreno y terminó con `PASS DISTRIBUTION` tras desinstalar y comprobar que el puerto estaba libre. Los siete NBM del ZIP r18 coincidieron por SHA-256 con los usados en las pruebas.
