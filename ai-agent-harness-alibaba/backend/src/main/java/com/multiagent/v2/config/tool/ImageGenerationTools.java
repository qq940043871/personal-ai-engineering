package com.multiagent.v2.config.tool;

import com.multiagent.v2.entity.ToolEntity;

public class ImageGenerationTools {

    public static ToolTemplate getTextToImageTemplate() {
        return ToolTemplate.builder()
                .name("文生图")
                .description("根据文本提示词生成图片，使用 Agnes Image 2.5 Flash 模型")
                .functionName("image_text2img")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_IMAGE)
                .provider("agnes")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"prompt\":{\"type\":\"string\",\"description\":\"图片生成提示词，支持中英文，建议不超过300个汉字或600个英文单词\"},\"model\":{\"type\":\"string\",\"description\":\"模型名称，默认 agnes-image-2.5-flash\"},\"size\":{\"type\":\"string\",\"description\":\"输出尺寸档位：1K/2K/3K/4K，或宽x高（如1024x768），默认2K\"},\"ratio\":{\"type\":\"string\",\"description\":\"宽高比，可选：1:1、3:4、4:3、16:9、9:16、2:3、3:2、21:9，默认1:1\"},\"responseFormat\":{\"type\":\"string\",\"description\":\"返回格式：url或b64_json，默认url\"},\"savePath\":{\"type\":\"string\",\"description\":\"保存到本地的文件路径（相对工作空间路径或绝对路径），可选\"},\"workspaceId\":{\"type\":\"integer\",\"description\":\"工作空间ID，用于解析相对路径，可选\"}},\"required\":[\"prompt\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"message\":{\"type\":\"string\"},\"imageUrl\":{\"type\":\"string\"},\"imageBase64\":{\"type\":\"string\"},\"size\":{\"type\":\"string\"},\"savedPath\":{\"type\":\"string\"},\"model\":{\"type\":\"string\"},\"generatedImages\":{\"type\":\"integer\"}}}")
                .version("3.0.0")
                .build();
    }

    public static ToolTemplate getImageToImageTemplate() {
        return ToolTemplate.builder()
                .name("图生图")
                .description("根据参考图片和文本提示词生成新图片，使用 Agnes Image 2.5 Flash 模型")
                .functionName("image_img2img")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_IMAGE)
                .provider("agnes")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"prompt\":{\"type\":\"string\",\"description\":\"图片生成提示词，支持中英文\"},\"image\":{\"type\":\"string\",\"description\":\"参考图片，支持URL或Base64编码（格式：data:image/png;base64,<编码>）\"},\"model\":{\"type\":\"string\",\"description\":\"模型名称，默认 agnes-image-2.5-flash\"},\"size\":{\"type\":\"string\",\"description\":\"输出尺寸档位：1K/2K/3K/4K，或宽x高（如1024x768），默认2K\"},\"ratio\":{\"type\":\"string\",\"description\":\"宽高比，可选：1:1、3:4、4:3、16:9、9:16、2:3、3:2、21:9，默认1:1\"},\"responseFormat\":{\"type\":\"string\",\"description\":\"返回格式：url或b64_json，默认url\"},\"savePath\":{\"type\":\"string\",\"description\":\"保存到本地的文件路径（相对工作空间路径或绝对路径），可选\"},\"workspaceId\":{\"type\":\"integer\",\"description\":\"工作空间ID，用于解析相对路径，可选\"}},\"required\":[\"prompt\",\"image\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"message\":{\"type\":\"string\"},\"imageUrl\":{\"type\":\"string\"},\"imageBase64\":{\"type\":\"string\"},\"size\":{\"type\":\"string\"},\"savedPath\":{\"type\":\"string\"},\"model\":{\"type\":\"string\"},\"generatedImages\":{\"type\":\"integer\"}}}")
                .version("3.0.0")
                .build();
    }

    public static ToolTemplate getMultiImageGenerationTemplate() {
        return ToolTemplate.builder()
                .name("多图融合生成")
                .description("根据多张参考图片和文本提示词生成新图片，使用 Agnes Image 2.5 Flash 模型，支持2-14张参考图")
                .functionName("image_multi2img")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_IMAGE)
                .provider("agnes")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"prompt\":{\"type\":\"string\",\"description\":\"图片生成提示词，支持中英文\"},\"images\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"参考图片列表，支持URL或Base64编码，2-14张\"},\"model\":{\"type\":\"string\",\"description\":\"模型名称，默认 agnes-image-2.5-flash\"},\"size\":{\"type\":\"string\",\"description\":\"输出尺寸档位：1K/2K/3K/4K，或宽x高（如1024x768），默认2K\"},\"ratio\":{\"type\":\"string\",\"description\":\"宽高比，可选：1:1、3:4、4:3、16:9、9:16、2:3、3:2、21:9，默认1:1\"},\"responseFormat\":{\"type\":\"string\",\"description\":\"返回格式：url或b64_json，默认url\"},\"savePath\":{\"type\":\"string\",\"description\":\"保存到本地的文件路径（相对工作空间路径或绝对路径），可选\"},\"workspaceId\":{\"type\":\"integer\",\"description\":\"工作空间ID，用于解析相对路径，可选\"}},\"required\":[\"prompt\",\"images\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"message\":{\"type\":\"string\"},\"imageUrl\":{\"type\":\"string\"},\"imageBase64\":{\"type\":\"string\"},\"size\":{\"type\":\"string\"},\"savedPath\":{\"type\":\"string\"},\"model\":{\"type\":\"string\"},\"generatedImages\":{\"type\":\"integer\"}}}")
                .version("3.0.0")
                .build();
    }
}
