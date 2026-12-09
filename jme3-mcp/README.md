# jme3-mcp

Servidor MCP integrado en jMonkeyEngine SDK. Un cliente conectado puede editar la escena abierta en Scene Composer, consultar materiales y editar sus colores y parámetros escalares en Material Editor y abrir, inspeccionar, medir, esculpir y pintar terrenos en Terrain Editor. El MCP abre y crea archivos `.j3o` de proyecto. Una raíz `Node` admite edición de jerarquía. En un `.j3o` con raíz `Geometry` se pueden editar las propiedades de la geometría persistente. Cada edición de escena aparece en el historial compartido del editor.

## Instalar en Windows desde una release

Descarga el archivo que termina en `-windows-x64.zip` y extrae todo su contenido en una carpeta permanente. Incluye la aplicación SDK, Java 25, los tres editores y el MCP instalado. Ejecuta `.\Connect-MCP.cmd codex` o `.\Connect-MCP.cmd claude` desde esa carpeta y abre un chat nuevo. Para integrar los plugins en un SDK compatible puedes compilar el ZIP de complementos desde el código fuente. [Guía de Windows](https://github.com/aldabarbosa96/jMonkeyEngine-MCP/blob/main/jme3-mcp/windows/README.md)

### Preparar una release de Windows

Con `JAVA_HOME` apuntando a un JDK 25 de Windows x64, ejecuta `.\gradlew.bat mcpWindowsRelease`. El paquete se construye con el ensamblado de distribución del SDK. En `build/distributions` se generan el ZIP, su `.sha256` y el texto `-notes.md` para la release de GitHub. Al subir una etiqueta `mcp-rN` que coincida con la revisión del paquete, GitHub Actions compila y prueba el ZIP en Windows antes de publicarlo. Puedes ejecutar el workflow **Windows MCP release** manualmente para validar una revisión sin publicarla. El ZIP de complementos para instalaciones existentes se genera con `mcpDistribution`.

Para comprobar el ZIP en Windows con ambos clientes CLI instalados, ejecuta `pwsh -File jme3-mcp/test/editor/windows-release.ps1 -Archive <ruta-al-zip>`. La prueba extrae el paquete fuera del repositorio, registra los clientes con configuraciones temporales y comprueba que un nodo de escena, un parámetro de material y una altura de terreno se conservan al guardar, cerrar y reabrir sus documentos con el SDK incluido. La instalación de prueba ocupa unos 1,4 GB en la carpeta temporal: se borra si la prueba pasa y se conserva si falla. `-KeepInstall` la conserva también cuando pasa.

## Conectar el puente Java desde el código fuente

Compila con un JDK 25. El lanzador anuncia el catálogo de los tres editores por stdio. Consultar las herramientas deja el SDK cerrado. La primera llamada arranca el SDK o se conecta a la ventana que ya usa el mismo perfil.

```powershell
.\gradlew.bat mcpLauncher
$java = (Resolve-Path "$env:JAVA_HOME/bin/java.exe").Path
$jar = (Resolve-Path 'build/launcher/jme-mcp.jar').Path
codex mcp add jme -- $java -jar $jar
claude mcp add --transport stdio --scope user jme -- $java -jar $jar
```

Usa el comando de tu cliente. Si ya hay una entrada HTTP llamada `jme`, sustitúyela en el ámbito en que la registraste. En Linux o macOS usa el ejecutable `bin/java`. Para una instalación independiente, extrae el ZIP, instala los NBM y registra `launcher/jme-mcp.jar` conservando su directorio hermano `lib/`. Configura `JME_SDK_EXECUTABLE` con el ejecutable del acceso directo y, si usas un perfil personalizado, `JME_SDK_USERDIR`. En este repo se usa el perfil de `gradlew run` por defecto. Un perfil nuevo puede mostrar el diálogo de bienvenida del SDK.

Puedes pedir «Abre la escena `C:/MisProyectos/MiJuego/assets/Scenes/Nivel.j3o` y muéstrame sus objetos». Las herramientas `open_scene`, `open_material` y `open_terrain` aceptan `path` con la ruta absoluta al archivo y abren su proyecto. También admiten la clave relativa `asset` y el identificador `project` de un proyecto abierto. Cambiar de escena conserva la protección habitual ante cambios pendientes.

Cada cliente obtiene una credencial temporal en memoria. NetBeans entrega la solicitud al SDK del perfil seleccionado. El puente confirma la identidad del proceso mediante un secreto de un solo uso en un archivo temporal privado y ejecuta las herramientas sobre HTTP local autenticado. Al desconectarse el cliente, el SDK revoca su credencial. Para el acceso HTTP directo opcional puedes seguir configurando `JME_MCP_TOKEN` como se describe a continuación.

En Windows, `codex exec --ephemeral` puede cerrar el SDK que arrancó al terminar el comando. Guarda los cambios antes de finalizar esa ejecución. Una ventana abierta de forma independiente permanece disponible.

## Compilar y ejecutar

Abre PowerShell en la raíz del repositorio y configura `JAVA_HOME` con un JDK 25 de 64 bits. Si has preparado una copia local de Temurin bajo `jdks/downloads`, puedes seleccionarla con el comando siguiente. La primera compilación descarga NetBeans 31 y las dependencias de Maven. La reconstrucción de las bibliotecas de escena requiere Git en el PATH. El wrapper incluye Gradle y el build usa el Ant integrado.

```powershell
$env:JAVA_HOME = (Resolve-Path './jdks/downloads/jdk-25.0.5.1+2').Path  # o la ruta de tu JDK 25
& "$env:JAVA_HOME/bin/java" -version
.\gradlew.bat buildSdk
```

La compilación desde este árbol instala el módulo en el clúster de desarrollo de la suite. El endpoint HTTP de puerto fijo se activa cuando el proceso del SDK recibe `JME_MCP_TOKEN` al arrancar. Para generar una credencial temporal y abrir el editor desde la misma terminal:

```powershell
$random = [byte[]]::new(32)
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($random)
$rng.Dispose()
$env:JME_MCP_TOKEN = [Convert]::ToBase64String($random)
.\gradlew.bat run
```

En Linux o macOS usa `./gradlew buildSdk`, `export JME_MCP_TOKEN="$(openssl rand -base64 32)"` y `./gradlew run`. Para desactivar el servicio, cierra el SDK y vuelve a arrancarlo con la variable eliminada. Para rotar la credencial, genera otro valor y reinicia ambos procesos con el mismo valor.

En el primer arranque, el SDK pide una carpeta donde almacenar proyectos. Elige un directorio con permisos de escritura. Después puedes crear o abrir el proyecto que quieras editar.

## Instalar el NBM en otro SDK compatible

Para obtener un ZIP con los siete plugins y las guías, ejecuta `.\gradlew.bat mcpDistribution` desde la raíz y extrae el archivo de `build/distributions`. Los NBM del ZIP están en `plugins/`. Para actualizar desde r17 a r18, selecciona juntos `com-jme3-gde-core.nbm` y `com-jme3-gde-mcp.nbm` en el gestor de plugins y reinicia cuando lo solicite. La prueba de migración se describe en [Terrain Editor](TERRAIN_EDITOR.md). La [matriz de aceptación](ACCEPTANCE.md) incluye las pruebas de instalación, clientes, escala y actualización.

Ejecuta `.\gradlew.bat mcpNbm` desde la raíz. En **Tools → Plugins → Downloaded → Add Plugins**, selecciona juntos `jme3-core-baselibs/build/com-jme3-gde-core-baselibs.nbm`, `jme3-core/build/com-jme3-gde-core.nbm`, `jme3-mcp/build/com-jme3-gde-mcp.nbm`, `jme3-materialeditor/build/com-jme3-gde-materials.nbm`, `jme3-terrain-editor/build/com-jme3-gde-terraineditor.nbm` y `jme3-scenecomposer/build/com-jme3-gde-scenecomposer.nbm`, y pulsa **Install**. Instala los módulos de la misma compilación para disponer de los controles del visor y del documento de material. Para generar mallas de navegación, instala también `jme3-navmesh-gen/build/com-jme3-gde-nmgen.nbm` de la misma compilación. Reinicia el SDK para cargar los módulos actualizados. La revisión probada usa módulos core y Scene Composer 3.10.0 y JDK 25.

### Escenas con ruedas o BitmapText

El SDK incorpora correcciones de persistencia en jme3-core 3.10.0-beta2 y Minie 9.0.3. Para cargar estas escenas desde un juego independiente utiliza los dos JAR generados en `build/mcp-runtime/jars/` en su classpath, sustituyendo las copias originales de esas versiones. Los emisores con formas basadas en malla también requieren el jme3-core corregido para recuperar sus vértices y normales al cargar la escena. Los clips, máscaras, pistas y referencias WAV/OGG se escriben como objetos nativos. Esta distribución conserva además el orden de mezcla de las capas al reabrir el modelo. Los archivos BitmapText antiguos que se guardaron sin fuente ni texto carecen de esos datos. Los parches reproducibles están en `jme3-mcp/runtime-patches/`.

## HTTP directo con Codex

El endpoint es `http://127.0.0.1:8765/mcp`. Ejecuta el registro una vez. Codex guarda el nombre de la variable en su configuración y lee su valor del entorno del cliente.

```powershell
codex mcp add jme3 --url http://127.0.0.1:8765/mcp --bearer-token-env-var JME_MCP_TOKEN
codex mcp get jme3
```

Para compartir la credencial temporal, puedes ejecutar el SDK en otra ventana PowerShell que herede el entorno. En el bloque anterior de arranque, sustituye la última línea por `Start-Process powershell -ArgumentList '-NoExit','-Command','.\gradlew.bat run'`. Arranca `codex` en la terminal original tras registrar el servidor. Un cliente de escritorio que ya estaba abierto debe reiniciarse con ese mismo entorno. En Codex CLI, `/mcp` muestra el estado de la conexión.

Los clientes que admiten Streamable HTTP también pueden usar la URL y enviar `Authorization: Bearer <token>` en cada petición. El servidor escucha únicamente en IPv4 loopback, exige el host y puerto configurados y comprueba el encabezado `Origin` cuando existe. El token concede las operaciones sobre la escena activa, incluido el guardado, además de la lectura y edición de color del material activo y la consulta del terreno.

La configuración de MCP se comparte entre los clientes locales de Codex que usan el mismo host. [Guía oficial de MCP en Codex](https://developers.openai.com/codex/mcp/).

## Procesamiento en Scene Composer

Con una escena abierta, llama a `list_scene_processors` para descubrir las acciones del SDK instalado. Para preparar dos niveles de detalle envía a `process_scene` los argumentos `{"id":"<id de geometría>","operation":"lod","phase":"plan","options":{"values":[0.4,0.7]}}`. Revisa el resultado y repite la llamada con `"phase":"apply"` para incorporarlo al historial del documento. Los parámetros de atlas, terrenos, cielos y navegación están en el [inventario de Scene Composer](SCENE_COMPOSER.md#procesar-una-selección).

## HTTP directo con Claude Code

En el directorio desde el que vayas a abrir Claude Code, un archivo `.mcp.json` puede referenciar la misma variable de entorno que usa el SDK. Arranca ambos con `JME_MCP_TOKEN` definido. La credencial se expande en el proceso del cliente.

```json
{
  "mcpServers": {
    "jme": {
      "type": "http",
      "url": "http://127.0.0.1:8765/mcp",
      "headers": {"Authorization": "Bearer ${JME_MCP_TOKEN}"}
    }
  }
}
```

Con una escena abierta, pide «Consulta el proyecto de la escena, crea un nodo llamado PruebaCliente, guarda, cierra, reabre el mismo archivo y confirma que contiene el nodo». La aceptación automática reproduce esta secuencia con los dos clientes.

## Reintentos y escenas grandes

Las llamadas existentes conservan su formato. Para una edición que el cliente pueda reenviar tras una desconexión, incluye un `requestId` UUID y un `expiresAt` en milisegundos Unix, como máximo diez minutos en el futuro. Reenvía exactamente los mismos argumentos y la misma fecha. Dos clientes que envían la misma edición reciben el mismo resultado. Una fecha vencida, una clave reutilizada con otros argumentos o una ventana llena devuelven un error antes de iniciar la edición. El servidor reserva hasta 256 solicitudes por ventana y mantiene sus resultados en memoria durante esa instancia del SDK. Después de reiniciar el SDK consulta la escena y su historial antes de decidir si corresponde otra edición.

`get_scene_request({"requestId":"…" })` indica si la operación está en preparación, ejecución, publicación, completada, cancelada o fallida. `cancel_scene_request` puede impedir que se publique una sonda o un procesamiento que sigue en preparación. El cálculo nativo ya iniciado puede terminar en segundo plano. Si la publicación ya ha comenzado, consulta el resultado y usa el historial del documento para revertirla.

`get_scene_tree({})` conserva la jerarquía completa. Con `{"limit":128,"offset":0}` devuelve los hijos directos de la raíz, su ID, el total y `nextOffset`. Continúa mientras `nextOffset < total`. Para descender, añade el ID de un nodo como `parent`. Los IDs duran hasta que cambia el documento. Reinicia la paginación si alguien reordena los hijos.

Un puerto ocupado queda registrado en el log del SDK y el módulo reintenta cada cinco segundos. Para elegir otro puerto, inicia el SDK con la propiedad JVM `-Djme.mcp.port=8766` y actualiza la URL en el cliente. Un token inválido requiere corregir el entorno y reiniciar el SDK.

## Flujo completo del Material Editor

Las herramientas de la versión r13 permiten editar el texto, aplicar lotes atómicos con revisión, manejar el historial nativo, cambiar de vista y almacenar imágenes PNG de proyecto. La matriz incluye los nombres de las herramientas, sus límites y las pruebas de aceptación. [Cobertura del Material Editor](MATERIAL_EDITOR.md)

## Herramientas

| Herramienta | Argumentos de ejemplo | Resultado |
| --- | --- | --- |
| `open_terrain` | `{"asset":"Scenes/Landscape.j3o"}` | Abre un terreno en el editor nativo. Acepta un proyecto explícito. |
| `create_terrain`, `close_terrain` | `{"asset":"Scenes/Meseta.j3o","mode":"flat"}` (crear) | Crea y abre un documento con sus texturas. Admite colinas y mapas de alturas. El cierre permite guardar o descartar. |
| `rename_terrain`, `set_terrain_lod`, `generate_terrain_entropy`, `add_terrain_sky` | `{"multiplier":3.5}` (LOD) | Gestiona el terreno activo, sus mapas, los niveles de detalle y el cielo con historial nativo. |
| `set_terrain_layer`, `select_terrain_layer`, `remove_terrain_layer` | `{"layer":2,"diffuse":"Textures/rock.png","scale":8}` (configuración) | Gestiona las capas de TerrainLighting en el editor original. |
| `paint_terrain`, `set_terrain_surface`, `save_terrain` | `{"layer":2,"mode":"erase","points":[[8,8]],"radius":4,"strength":0.5}` (borrado) | Pinta por canal, configura la superficie y guarda terreno y mapas. |
| `sculpt_terrain` | `{"brush":"raise","points":[[8,8],[9,8]],"radius":5,"strength":0.5}` | Esculpe con los pinceles nativos y registra el trazo completo en el historial. |
| `get_terrain_history`, `undo_terrain`, `redo_terrain` | `{}` | Consulta, deshace o rehace desde el historial del Terrain Editor. |
| `sample_terrain_heights` | `{"points":[[0,0],[8,8]]}` | Lee alturas crudas en índices de la cuadrícula. |
| `get_active_terrain` | `{}` | Asset, nombre, tamaño en muestras por lado, definición del material y capas con índice, textura difusa, mapa normal y escala. Incluye ubicación en la jerarquía, transformación y tamaño de parche. [Hitos del Terrain Editor](TERRAIN_EDITOR.md). Se consulta el primer terreno del árbol, como en el editor. Las capas corresponden a los slots DiffuseMap/NormalMap de TerrainLighting. |
| `get_active_material` | `{}` | Ruta del asset, nombre, definición, indicador de cambios pendientes y parámetros con tipos jME y valores efectivos. Activa la pestaña del Material Editor antes de consultar. |
| `set_material_color` | `{"parameter":"Color","rgba":[0,1,0,1]}` | Cambia un parámetro declarado como Color en el .j3md. Cada componente RGBA admite valores de 0 a 1. Actualiza la vista previa y permite deshacer y rehacer desde el editor. |
| `set_material_scalar` | `{"parameter":"Shininess","value":32}` | Edita un `Float`, `Int` o `Boolean` declarado en el `.j3md` del material activo. Usa valores JSON numéricos o booleanos. Comparte vista previa, historial y modo de guardado con el editor. |
| `set_material_render_state` | `{"Wireframe":false,"DepthWrite":true,"DepthTest":true,"ColorWrite":true,"FaceCull":"Back","Blend":"Alpha","PolyOffset":[1,2]}` | Edita los campos indicados en una sola operación reversible. Consulta los siete valores en `get_active_material.renderState`. El orden del desplazamiento es factor, unidades. |
| `get_material_preview` / `set_material_preview` | `{}` / `{"shape":"Teapot","pbr":true,"animation":false}` | Lee o cambia los controles de la pestaña activa. Las formas disponibles son `Sphere`, `Box`, `Quad` y `Teapot`. |
| `capture_material_preview` | `{}` | Devuelve la miniatura del panel en PNG. Si falla la carga del shader, la captura comunica el error. |
| `list_material_textures` | `{}` | Enumera las texturas del proyecto del material activo mediante el índice nativo. |
| `set_material_texture` | `{"parameter":"NormalMap","asset":"Textures/Normal.png","flipY":true,"wrap":{"S":"Repeat","T":"EdgeClamp"},"minFilter":"Trilinear","magFilter":"Nearest"}` | Asigna un recurso existente y reemplaza las opciones del muestreador. Las opciones omitidas toman los valores del cargador. `repeat` aplica repetición global y es alternativo a `wrap` por eje. Para retirar el mapa usa `reset_material_parameter`. |
| `set_material_vector` | `{"parameter":"HSVOffset","value":[-0.1,0.2,0.125]}` | Escribe los componentes finitos de un Vector2, Vector3 o Vector4 declarado en el .j3md. Los colores tienen su herramienta RGBA. |
| `list_material_documents` | `{}` | Enumera proyectos, claves de materiales y definiciones, pestañas abiertas, documento enfocado y cambios pendientes. |
| `create_material` / `open_material` | `{"project":"<project>","asset":"Materials/Metal.j3m","definition":"Common/MatDefs/Light/Lighting.j3md"}` | Usa el identificador de proyecto devuelto por la lista. La creación admite nombre opcional y exige una carpeta existente. Al abrir solo hacen falta proyecto y asset. |
| `save_material` / `save_material_as` | `{}` / `{"asset":"Materials/Copia.j3m"}` | Guarda con el editor o abre una copia nueva del búfer actual. El original conserva su pestaña y sus cambios pendientes. |
| `close_material` | `{"onModified":"save"}` | Admite `save`, `discard` y `cancel`. El valor predeterminado protege los borradores. |
| `rename_material` | `{"name":"Metal cepillado"}` | Cambia el nombre interno del material; la ruta del asset se conserva. |
| `change_material_definition` | `{"definition":"Common/MatDefs/Light/Lighting.j3md"}` | Conserva los parámetros explícitos compatibles. Si alguno falta o cambia de tipo, devuelve sus nombres. `onIncompatible:"drop"` permite quitarlos en una edición reversible. |
| `reset_material_parameter` | `{"parameter":"Shininess"}` | Elimina la asignación explícita. `get_active_material` devuelve `explicit`, `default` y el valor efectivo por parámetro. |
| `get_viewport` | `{}` | Cámara, dirección y centro de órbita, proyección, planos de recorte, cursor mundial y estado de la barra de herramientas. El FOV vertical se expresa en grados y solo se devuelve en perspectiva. |
| `set_scene_cursor` | `{"toSelection":true}` o `{"position":[2,0,3]}` | Sitúa el cursor en el objeto seleccionado o en coordenadas mundiales. Actualiza el centro de órbita como al colocar el cursor en el visor. |
| `set_viewport_camera` | `{"position":[4,3,6],"lookAt":[0,1,0],"projection":"perspective","fov":55,"near":0.1,"far":500}` | Controla la cámara del editor. Admite también proyección orthographic o una vista nativa en una llamada separada, por ejemplo {"view":"top"}. Vistas: front, back, left, right, top, bottom. |
| `set_viewport_options` | `{"grid":true,"snapGrid":true,"tool":"rotate","space":"local"}` | Controla rejilla, contorno de selección, ajuste a rejilla o escena, selección de terreno o geometrías y el gizmo (select/move/rotate/scale en local/global/camera). Estos ajustes afectan a las herramientas interactivas. |
| `add_audio_node` | `{"name":"Ambiente","asset":"Sounds/viento.wav"}` | Carga un WAV u OGG del proyecto en memoria y lo añade a la escena. Admite un `parent` opcional. |
| `update_audio_node` | `{"id":"…","volume":0.4,"pitch":1,"looping":true}` | Ajusta volumen, tono (0,5 a 2), bucle, posición 3D (`positional`), distancia de referencia y distancia máxima. El audio posicional requiere un archivo mono. |
| `preview_audio` | `{"id":"…","action":"play"}` | Reproduce, pausa o detiene con el dispositivo de audio del SDK. Las acciones son `play`, `pause` y `stop`. |
| `add_particle_emitter` | `{"name":"Chispas","parent":"…"}` | Crea un emisor de triángulos con forma esférica y material de partículas. El padre predeterminado es la raíz. |
| `update_particle_emitter` | `{"id":"…","capacity":24,"rate":0,"lowLife":2,"highLife":4,"gravity":[0,-2,0]}` | Configura capacidad, emisión por segundo, vida en segundos, tamaños y colores RGBA iniciales y finales, gravedad y activación. |
| `preview_particles` | `{"id":"…","action":"emit"}` | Llena el emisor o vacía sus partículas con `clear` y devuelve el número de partículas vivas. Con `rate` igual a cero solo se emiten ráfagas manuales. |
| `add_scene_control` | `{"id":"…","type":"rigidBody","mass":2,"friction":0.5}` | Admite rigidBody, character, motionPath, ghost, vehicle y project. ghost y vehicle admiten halfExtents para la caja. project requiere className. La masa cero crea un cuerpo estático. El campo id de la respuesta identifica el control. |
| `update_scene_control` | `{"id":"…","controlId":"…","restitution":0.4}` | Cambia las propiedades compatibles. Para un chasis admite masa, fricción, amortiguación y suspensión. Con la simulación detenida, collisionShape admite box, sphere, capsule, cone, cylinder, hull y mesh. Para caja indica halfExtents, para esfera radius y para cápsulas, conos y cilindros indica radius, height y opcionalmente axis. hull y mesh usan la geometría del objeto. |
| `remove_scene_control` | `{"id":"…","controlId":"…"}` | Quita un control compatible. Deshacer restaura la instancia en su posición original. |
| `get_property_sheet` | `{"id":"…","path":[0]}` | Lee la hoja del Scene Explorer. Omite path para empezar por el objeto y recorre children por índice para consultar una malla, un control u otro nodo auxiliar. editorWritable describe el permiso del SDK. |
| `edit_vehicle_wheel` | `{"id":"…","controlId":"…","action":"add","location":[1,0,1],"radius":0.5,"front":true}` | Añade una rueda. Para ajustar o retirar una existente usa update o remove e indica index. Admite deshacer y rehacer. |
| `set_bitmap_text` | `{"id":"…","text":"Salida","color":[1,1,0,1]}` | Edita texto y color RGBA en un BitmapText existente. Un color inicial implícito se presenta y restaura como blanco. |
| `get_scene_dependencies` | `{}` | Devuelve las referencias actuales a modelos y materiales con el ID del propietario. loaded y missingAtLoad describen la última carga del documento. |
| `replace_model_link` | `{"id":"…","asset":"Models/Silla.j3o"}` | Actualiza o repara un enlace de un solo modelo. Conserva el nodo, su transformación y el historial local. |
| `embed_material` | `{"id":"…"}` | Copia el material asignado dentro de la geometría. Las otras instancias siguen utilizando el material anterior. |
| `reorder_scene_control` | `{"id":"…","controlId":"…","index":0}` | Mueve el control a su índice final contando desde cero. |
| `preview_controls` | `{"id":"…","enabled":true}` | Activa o detiene los controles compatibles en toda la rama. |
| `preview_motion_path` | `{"id":"…","controlId":"…","action":"show"}` | Muestra u oculta la trayectoria con show y hide. play y stop controlan la reproducción. |
| `set_project_property` | `{"id":"…","controlId":"…","property":"score","value":7}` | Edita una propiedad listada en projectProperties. Para un Savable almacenado como dato de usuario indica key en lugar de controlId. Usa rutas como settings.offset para propiedades anidadas. get_object_properties admite el mismo selector y ruta para consultar el tipo y la capacidad de edición. |
| `get_physics_preview` | `{}` | Consulta si está activa la simulación nativa del Scene Composer. |
| `set_physics_preview` | `{"enabled":true}` | Inicia o detiene la simulación del SDK sobre la escena abierta. Detenerla deja los objetos en su posición simulada; guardar después puede persistir esa posición. |
| `set_render_properties` | `{"id":"…","cullHint":"Dynamic","shadowMode":"CastAndReceive","queueBucket":"Opaque"}` | Cambia las propiedades locales del objeto y permite deshacerlas. meshMode asigna una copia local de la malla con la topología elegida. Para elegir un nivel LOD ya presente en la malla, usa lodLevel; el nivel activo es de sesión en jME. |
| `assign_material` | `{"id":"…","asset":"Materials/Metal.j3m"}` | Asigna un material del proyecto a una geometría y actualiza la suscripción del editor para ese material. |
| `link_model` | `{"parent":"…","asset":"Models/Silla.j3o"}` | Crea una referencia externa bajo el padre indicado o la raíz. Al reabrir la escena se carga el modelo por su clave. Transforma el nodo de enlace para colocar la instancia; para editar su contenido abre el modelo de origen. |
| `bake_light_probe` | `{"id":"…","name":"Interior","position":[0,2,0],"radius":8,"quality":"fast"}` | Captura la escena activa con la cámara de entorno del SDK y asocia la sonda al objeto indicado. Devuelve el ID de la sonda una vez generados los mapas. Para regenerarlos incluye lightId. Admite calidad fast o high y deshacer/rehacer. |
| `get_object_properties` | `{"id":"…"}` | Nombre, propiedades de render, malla y LOD, claves de material y modelo, datos de usuario y luces locales. Las sondas incluyen posición, radio, estado y número de mipmaps. |
| `rename_object` | `{"id":"…","name":"Lámpara"}` | Renombra el objeto conservando su ID de sesión. |
| `set_user_data` | `{"id":"…","key":"precio","type":"Long","value":"9007199254740993"}` | Crea o actualiza un dato del objeto. Admite String, Int, Float, Boolean y Long. Los vectores, cuaterniones, colores y matrices reciben listas numéricas. Transform recibe translation, rotation y scale. Savable recibe el nombre completo de una clase compatible del proyecto o del motor con constructor público vacío. El valor se transmite como texto para conservar los enteros de 64 bits. |
| `remove_user_data` | `{"id":"…","key":"precio"}` | Elimina la entrada y permite recuperar el valor original mediante deshacer. |
| `add_light` | `{"id":"…","type":"point","name":"Bombilla","radius":8,"color":[1,0.8,0.6]}` | Añade una luz al objeto. El campo id de la respuesta identifica la luz. Tipos admitidos: ambient, directional, point y spot. |
| `update_light` | `{"id":"…","lightId":"…","enabled":true,"position":[0,3,0]}` | Cambia la luz existente. Acepta nombre, activación y color RGB lineal. Según el tipo admite posición y dirección mundiales, radius de una puntual, o range, innerAngle y outerAngle de un foco (semiángulos en radianes). En sondas, areaType admite Spherical u OrientedBox. extents contiene las tres semidimensiones de la caja. |
| `remove_light` | `{"id":"…","lightId":"…"}` | Desvincula la luz del objeto. Usa el ID del propietario y el de su luz devuelto al consultar sus propiedades. |
| `get_selection` | `{}` | IDs de los objetos de escena seleccionados en Scene Explorer. |
| `select_object` | `{"id":"…"}` | Selecciona el objeto en el visor y el explorador. Con lightId selecciona la luz adjunta para trabajar con el gizmo nativo disponible. |
| `create_node` | `{"name":"Mobiliario","parent":"…"}` | Crea un nodo de agrupación. Sin parent se añade a la raíz. |
| `duplicate_object` | `{"id":"…"}` | Clona el objeto y sus hijos bajo el mismo padre, devuelve un ID nuevo y aplica el desplazamiento local del atajo nativo (+1, 0, +1). |
| `reparent_object` | `{"id":"…","parent":"…","index":0}` | Mueve el objeto bajo un nodo y conserva su transformación local. El índice final empieza en cero y por defecto se añade al final. Con un padre transformado puede cambiar la posición en el mundo. |
| `get_scene_tree` | `{}` | Jerarquía con identificador opaco, nombre, tipo y transformación local. |
| `list_assets` | `{}` | Rutas relativas de los archivos de la carpeta de assets del proyecto de la escena. |
| `create_primitive` | `{"shape":"box","name":"Caja"}` | Crea `box`, `sphere`, `cylinder`, `line`, `quad`, `wireBox` o `wireSphere`. El padre opcional se indica con `parent`. |
| `add_model` | `{"asset":"Models/Robot.j3o"}` | ID del modelo añadido. Elige un archivo `.j3o` listado en el proyecto. |
| `transform_object` | `{"id":"…","translation":[1,2,0],"rotation":[0,1.57,0],"scale":[2,1,1]}` | Aplica los campos presentes. Coordenadas locales absolutas y ángulos en radianes según `Quaternion.fromAngles`. |
| `delete_object` | `{"id":"…"}` | Quita el objeto de su padre. Deshacer restaura la posición entre sus hermanos. |
| `take_screenshot` | `{}` | Contenido MCP de imagen PNG del visor. Mantén el visor visible. |
| `save_scene` | `{}` | Nombre del archivo guardado con el escritor del editor. |

En cada parámetro de textura, `get_active_material` expone la clave, el tipo, la inversión vertical, los filtros y los modos de cada eje. `projectFilePresent` indica si la clave existe en la carpeta de assets del proyecto. Un recurso de una biblioteca puede resolverse aunque este campo sea falso. La escritura comprueba que el archivo se carga con el tipo requerido antes de cambiar el documento.

### Construcción y manejo de escenas

| Herramientas | Uso |
| --- | --- |
| `list_scene_documents`, `list_assets` | Descubrir las escenas de los proyectos abiertos y el documento activo. Usar el identificador `project` devuelto por el SDK para distinguir assets homónimos. |
| `create_scene`, `open_scene`, `save_scene_as`, `close_scene` | Crear o activar con `{"project":"…","asset":"Scenes/Sala.j3o"}`. El directorio debe existir. Al sustituir o cerrar una escena modificada, `onModified` acepta `save`, `discard` o `cancel` (predeterminado). Guardar como activa una copia nueva en el mismo proyecto y conserva el original en disco. |
| `get_scene_history`, `undo_scene`, `redo_scene` | Leer los nombres y disponibilidad de los pasos nativos y ejecutarlos. Se puede enviar el ID `root` obtenido de `get_scene_tree` para comprobar el documento. El SDK descarta el historial al cambiar de archivo. |
| `set_scene_selection` | `{"mode":"replace","ids":["…","…"]}`. Los modos son `replace`, `add`, `remove` y `clear`. El explorador admite varios nodos y el manipulador nativo muestra el principal. |
| `scene_batch` | `{"action":"move","ids":["…","…"],"parent":"…","index":0}`. Admite `copy`, `cut`, `paste`, `move`, `duplicate` y `delete`. Pegar acepta padre e índice. El portapapeles de escena del MCP conserva copias serializadas durante la sesión. Los assets externos se resuelven en el proyecto de destino. |
| `transform_objects` | `{"ids":["…"],"operation":"translate","space":"global","axes":"xz","delta":[1,0,2]}`. Para `rotate` usar radianes y para `scale` factores positivos. `toCursor` usa el cursor actual. `preview:true` devuelve las transformaciones locales propuestas. Omitirlo confirma la operación como un solo paso del historial. Los descendientes de un ascendiente incluido se procesan con él. |
| `pick_scene_object`, `frame_object`, `navigate_viewport` | Consultar la intersección más próxima con `{"x":320,"y":240}` en píxeles desde arriba a la izquierda, encuadrar por ID y navegar con `pan`, `orbit`, `zoom` o `focusCursor`. El zoom recibe un `factor`; la órbita usa `delta:[yaw,pitch,0]` en radianes. |
| `get_viewer_display`, `set_viewer_display` | Consultar y accionar los seis interruptores de la barra del visor. Por ejemplo, `{"wireframe":true,"stats":true}`. También están disponibles `cameraLight`, `normals`, `pbrSky` y `filters`. |

Para crear primitivas, las cajas reciben `extents` (semiejes), las esferas y cilindros admiten `radius`, `zSamples` y `radialSamples`, y el cilindro también `height`, `closed` e `inverted`. La esfera admite `evenSlices` e `interior`. Para el quad usar `width`, `height`, `centered` y `flipCoords`; para la línea, `start` y `end`; para la esfera de alambre, `radius`. Se puede elegir una definición nativa de material y un color RGBA lineal o `randomColor:true`.

### Audio, partículas y animación

| Operación | Uso desde Scene Composer |
| --- | --- |
| `replace_audio_clip` | Envía `{"id":"…","asset":"Sounds/ambiente.ogg"}`. Conserva el nodo, sus controles y sus referencias. Detiene la reproducción y vuelve al comienzo del clip. Un clip estéreo desactiva el sonido posicional. Deshacer recupera el clip, el desplazamiento y la configuración anteriores. |
| `update_audio_node` | Dirección y velocidad son vectores de tres componentes. Usa `directional`, `innerAngle` y `outerAngle` en grados, `timeOffset` en segundos, `velocityFromTranslation` y `reverbEnabled`. Tanto `dryFilter` como `reverbFilter` admiten `{"volume":0.8,"highFreqVolume":0.3}` o `null` para retirarlos. |
| `update_particle_emitter` | Admite `meshType` (Point o Triangle), `worldSpace`, `faceNormal`, `facingVelocity`, `rotateSpeed` en rad/s, `randomAngle`, `randomImage` e `imagesX/Y` para el atlas. Usa `assign_material` con un material de partículas del proyecto. |
| Forma e influenciador | `shape` acepta `point` con `point`, `sphere` con `center,radius`, `box` con `min,max`, o `meshVertex`, `meshFace` y `meshConvex` con `geometryId`. El emisor toma una copia de la superficie en coordenadas locales. `influencer` acepta `default`, `empty`, `radial`, `newtonian` o `project`. Por ejemplo, `{"type":"radial","origin":[0,0,0],"radialVelocity":2,"horizontal":true}`. Para una clase compilada del proyecto, indica `className` y opcionalmente un objeto `properties`. |
| `preview_particles` | Pasa el ID de un emisor o de un nodo con varios emisores. `emit` y `clear` devuelven el número de emisores y el total de partículas visibles. Usa `take_screenshot` para capturar el visor. |
| `edit_animation` moderna | En el objeto con AnimComposer, `{"id":"…","action":"layer","layer":"Tronco","joints":["Columna","Brazo"]}` crea o sustituye una capa con una máscara de articulaciones explícitas. Omite `joints` para usar la capa completa. Con SkinningControl, `{"id":"…","action":"attachJoint","joint":"Mano"}` crea el nodo nativo de anclaje. Su ID aparece en `get_scene_tree` y permite colocar hijos con `reparent_object`. |
| `preview_animation` | En el mismo objeto, `{"id":"…","system":"modern","action":"play","clip":"Andar","layer":"Tronco","loop":true}`. Usa `seek` con `time` en segundos o `stop` para esa capa. Con `system:"legacy"` indica un `channel` desde cero, `speed` y `loopMode` (Loop, DontLoop o Cycle). El índice inmediatamente posterior al último canal crea uno al reproducir. |
| `edit_animation` heredada | `{"id":"…","action":"extract","clip":"Secuencia","name":"Salto","startFrame":4,"endFrame":12}` copia un intervalo inclusivo de pistas óseas y ajusta sus tiempos al nuevo origen. `addAudioTrack` y `addEffectTrack` reciben `clip`, `target` (ID de un descendiente compatible) y `offset` en segundos. |
| `animation_track_visibility` | Lee los filtros del explorador con el ID del objeto que contiene AnimControl. Envía los booleanos `bone`, `audio` o `effect` para cambiar las pistas visibles en la interfaz. |

`get_object_properties` expone `animComposer`, `joints` y `legacyAnimation` cuando el objeto contiene esos controles. Detén las capas o canales de previsualización antes de guardar. Los clips modernos y heredados admiten `renameClip` y `removeClip` con `system`. Con `removeLayer` puedes retirar una capa adicional. En una animación heredada, `updateTrack` recibe el índice `track` y un nuevo `target` u `offset` para pistas de sonido o efectos. Para retirar una pista utiliza `removeTrack`. La escena guarda los clips, el orden de las capas, las máscaras, las pistas y los anclajes. La posición de reproducción y los filtros del explorador pertenecen a la sesión.

Para inspeccionar una fuente o un emisor, consulta los campos `audio` o `emitter` de `get_object_properties`. Las ediciones se integran en el historial del Scene Composer y se guardan con `save_scene`. Las previsualizaciones actúan sobre la sesión y dejan intactos el historial y el estado de guardado.

Consulta `get_object_properties` para obtener los controles asociados a un objeto, sus clases, índices e identificadores de sesión. El MCP edita `rigidBody` (masa, fricción, restitución, amortiguación, cinemática y activación), `character` (cápsula, escalón, salto, caída, pendiente en radianes y activación) y `motionPath` (puntos de paso y velocidad). Define el radio y la altura de la cápsula al crearla. Los controles físicos también exponen gravedad, grupo y máscara de colisión. Activa protectGravity para conservar la gravedad propia del cuerpo rígido al entrar en el espacio físico. En una trayectoria, cada punto tiene tres coordenadas. Consulta las ruedas del chasis en `wheels`. Detén la simulación antes de añadir, ajustar o eliminar una rueda. Los índices empiezan en cero.

Los IDs se mantienen mientras el objeto vive en la sesión. Después de reabrir el documento vuelve a consultar el árbol. Los nombres pueden repetirse. Los cambios se guardan al invocar `save_scene` o al guardar desde el SDK.

## Prueba en el editor

El [inventario de Scene Composer](SCENE_COMPOSER.md) relaciona las acciones del SDK con las herramientas MCP. Incluye los dos modos de visor, la escena de aceptación y los resultados de compatibilidad. El parámetro `-Viewport panel` o `-Viewport canvas` selecciona el visor en el perfil temporal de la regresión.

Para ejecutar la regresión gráfica en Windows, compila la suite con `buildSdk` y ejecuta `pwsh -File jme3-mcp/test/editor/run.ps1` desde una terminal con `JAVA_HOME` apuntando al JDK 25. La prueba abre el SDK con un perfil y credencial de prueba, comprueba creación, transformación, deshacer/rehacer, guardado y reapertura de una escena, y verifica el cambio de color del material en la vista previa y en disco. También abre un terreno con la acción nativa del SDK y compara su identidad y sus capas con los datos del proyecto de prueba. Cierra el SDK al terminar. El informe queda en `jme3-mcp/build/regression/<ejecución>/regression.log`. Se conservan las 10 últimas ejecuciones. Las que pasan se quedan sin la copia del SDK ni las cachés (ver `ACCEPTANCE.md`).

En la suite compilada desde este árbol, `get_active_material` lee el texto visible del editor (`source: "editor"`), incluso con **save immediately** desactivado. Los valores se devuelven en la representación textual de jME o como `null` para parámetros sin valor. Con **save immediately** activado, editar, deshacer y rehacer escriben el archivo. Con la opción desactivada, guarda desde el editor para persistir el resultado. Un error de análisis del material se comunica como error de herramienta.

Con el servidor en ejecución y la misma credencial en la terminal, `py -3 jme3-mcp/test/test_transport.py` en Windows o `python3 jme3-mcp/test/test_transport.py` en Linux y macOS verifica la autenticación, el origen, la negociación del protocolo y el catálogo. Puedes ejecutar esta prueba antes de abrir un proyecto.

1. Crea un proyecto de prueba y una escena jMonkeyEngine en su carpeta de assets. Abre el archivo en Scene Composer. Para probar `add_model`, coloca también un segundo modelo `.j3o` en los assets del proyecto.
2. Pide a Codex «Consulta la escena activa y los assets. Crea una caja llamada Prueba MCP, muévela a [1, 0, 0] y captura el visor». Verifica el resultado en el visor y en Scene Explorer.
3. Usa Deshacer y Rehacer en el SDK y consulta de nuevo las coordenadas. Añade el segundo modelo por su clave relativa. Elimina la caja por su ID y deshaz la eliminación.
4. Guarda, cierra y vuelve a abrir la escena. Comprueba los nombres, posiciones y modelos persistidos. Al cerrar el documento, una nueva llamada de edición debe devolver un error de herramienta.

Si la conexión devuelve 401, comprueba que cliente y editor heredaron la misma credencial. Para 403, comprueba que usas la URL literal con `127.0.0.1` y el puerto indicado. Si el puerto está ocupado o el token es inválido, consulta el registro del IDE. Un error de escena activa se resuelve abriendo el documento en Scene Composer.
