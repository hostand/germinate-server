/*
 * COUSIN: where an image came from (images imported from an external source, e.g. the thumbnail of a Genesys image):
 * the source, its identifier there and the address of the original, shown when the image is opened. Removed with its
 * image.
 */
CREATE TABLE IF NOT EXISTS `cousin_image_sources` (
  `image_id` int NOT NULL COMMENT 'The image (images.id).',
  `source` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'The source, e.g. genesys.',
  `source_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT 'The identifier of the image in the source (Genesys: its UUID).',
  `url` text CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT 'The address of the original image in the source.',
  `created_on` datetime NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`image_id`) USING BTREE,
  INDEX `cousin_image_sources_source`(`source`) USING BTREE,
  CONSTRAINT `cousin_image_sources_ibfk_images` FOREIGN KEY (`image_id`) REFERENCES `images` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci ROW_FORMAT = DYNAMIC;
