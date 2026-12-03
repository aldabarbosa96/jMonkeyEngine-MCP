"""Run against the SDK started with the same JME_MCP_TOKEN. Python 3.9+."""

import json
import os
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen


class TransportTest(unittest.TestCase):
    endpoint = "http://127.0.0.1:" + os.environ.get("JME_MCP_PORT", "8765") + "/mcp"

    def post(self, message, **headers):
        request = Request(self.endpoint, json.dumps(message).encode(), {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
            **headers,
        })
        with urlopen(request, timeout=10) as response:
            body = response.read()
            return json.loads(body) if body else None

    def test_requires_credentials(self):
        with self.assertRaises(HTTPError) as response:
            self.post({"jsonrpc": "2.0", "id": 1, "method": "ping"})
        self.assertEqual(response.exception.code, 401)

    def test_rejects_wrong_token(self):
        with self.assertRaises(HTTPError) as response:
            self.post({"jsonrpc": "2.0", "id": 1, "method": "ping"},
                      Authorization="Bearer invalid-test-token")
        self.assertEqual(response.exception.code, 401)

    def test_rejects_foreign_origin(self):
        with self.assertRaises(HTTPError) as response:
            self.post({"jsonrpc": "2.0", "id": 1, "method": "ping"},
                      Authorization="Bearer " + os.environ["JME_MCP_TOKEN"],
                      Origin="https://example.invalid")
        self.assertEqual(response.exception.code, 403)

    def test_initialize_and_discover_editor_tools(self):
        headers = {"Authorization": "Bearer " + os.environ["JME_MCP_TOKEN"]}
        reply = self.post({
            "jsonrpc": "2.0", "id": 1, "method": "initialize",
            "params": {"protocolVersion": "2025-11-25", "capabilities": {},
                       "clientInfo": {"name": "jme3-mcp-test", "version": "1"}},
        }, **headers)
        self.assertEqual(reply["result"]["serverInfo"]["name"], "jme3-mcp")
        headers["MCP-Protocol-Version"] = reply["result"]["protocolVersion"]
        self.post({"jsonrpc": "2.0", "method": "notifications/initialized"}, **headers)
        reply = self.post({"jsonrpc": "2.0", "id": 2, "method": "tools/list"}, **headers)
        names = {tool["name"] for tool in reply["result"]["tools"]}
        self.assertTrue({"get_scene_tree", "list_assets", "create_primitive", "add_model",
                         "transform_object", "delete_object", "take_screenshot", "save_scene",
                         "get_object_properties", "rename_object", "set_user_data", "remove_user_data",
                         "get_property_sheet","set_bitmap_text","embed_material","replace_model_link","get_scene_dependencies",
                         "set_project_property","reorder_scene_control","preview_controls","preview_motion_path","edit_vehicle_wheel",
                         "add_light", "update_light", "remove_light", "get_viewport", "set_viewport_options", "set_scene_cursor", "set_viewport_camera",
                         "add_audio_node","update_audio_node","replace_audio_clip","preview_audio","add_particle_emitter","update_particle_emitter","preview_particles",
                         "edit_animation","preview_animation","animation_track_visibility",
                         "add_scene_control","update_scene_control","remove_scene_control","get_physics_preview","set_physics_preview",
                         "set_render_properties", "assign_material", "link_model", "bake_light_probe", "get_selection", "select_object", "create_node", "duplicate_object", "reparent_object",
                         "list_scene_processors", "process_scene", "list_scene_documents", "create_scene", "open_scene", "close_scene", "save_scene_as",
                         "get_scene_history", "undo_scene", "redo_scene", "set_scene_selection", "scene_batch",
                         "transform_objects", "pick_scene_object", "frame_object", "navigate_viewport",
                         "list_material_documents","create_material","open_material","save_material","save_material_as","close_material",
                         "rename_material","change_material_definition","reset_material_parameter",
                         "list_material_textures","set_material_texture","set_material_vector",
                         "set_material_render_state","get_material_preview","set_material_preview","capture_material_preview",
                         "get_material_source","replace_material_source","material_batch","set_material_editor_options",
                         "get_material_history","undo_material","redo_material","store_material_texture",
                         "get_viewer_display", "set_viewer_display", "get_active_material", "set_material_color", "set_material_scalar", "get_active_terrain", "open_terrain", "sample_terrain_heights","sculpt_terrain","get_terrain_history","undo_terrain","redo_terrain","set_terrain_layer","select_terrain_layer","remove_terrain_layer","paint_terrain","set_terrain_surface","save_terrain","create_terrain","close_terrain","rename_terrain","set_terrain_lod","generate_terrain_entropy","add_terrain_sky"} <= names)


if __name__ == "__main__":
    unittest.main()
