-- V11: volver a descargar los nombres e imágenes de poderes, mejoras y objetos.
--
-- Hasta V10 el lector solo buscaba la imagen en una ruta fija y la Metadata no la entregaba ahí: todas quedaron en NULL.
-- Ahora el lector la busca en cualquier parte del bloque. Marcar el último intento como muy antiguo hace que el próximo
-- arranque vuelva a pedir los tres recursos (no borra nada; si la descarga falla, se conserva lo que ya había).
UPDATE the_archivist.object_names_sync SET attempted_at = TIMESTAMPTZ '2000-01-01 00:00:00+00';
