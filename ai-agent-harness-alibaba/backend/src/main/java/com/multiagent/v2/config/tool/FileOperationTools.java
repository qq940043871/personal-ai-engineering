package com.multiagent.v2.config.tool;

import com.multiagent.v2.entity.ToolEntity;

public class FileOperationTools {

    public static ToolTemplate getCreateFileTemplate() {
        return ToolTemplate.builder()
                .name("创建文件")
                .description("在指定路径创建新文件，可以写入初始内容")
                .functionName("file_create")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_FILE)
                .provider("builtin")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"filePath\":{\"type\":\"string\",\"description\":\"文件完整路径，例如：d:/project/test.txt\"},\"content\":{\"type\":\"string\",\"description\":\"文件初始内容，可为空\"},\"overwrite\":{\"type\":\"boolean\",\"description\":\"如果文件已存在是否覆盖，默认false\"}},\"required\":[\"filePath\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"message\":{\"type\":\"string\"},\"filePath\":{\"type\":\"string\"}}}")
                .version("2.0.0")
                .build();
    }

    public static ToolTemplate getReadFileTemplate() {
        return ToolTemplate.builder()
                .name("阅读文件")
                .description("读取指定文件的内容")
                .functionName("file_read")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_FILE)
                .provider("builtin")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"filePath\":{\"type\":\"string\",\"description\":\"文件完整路径\"},\"offset\":{\"type\":\"integer\",\"description\":\"开始读取的行号，从0开始，可选\"},\"limit\":{\"type\":\"integer\",\"description\":\"读取的行数限制，可选\"}},\"required\":[\"filePath\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"content\":{\"type\":\"string\"},\"filePath\":{\"type\":\"string\"},\"totalLines\":{\"type\":\"integer\"}}}")
                .version("2.0.0")
                .build();
    }

    public static ToolTemplate getListFilesTemplate() {
        return ToolTemplate.builder()
                .name("查询文件列表")
                .description("列出指定目录下的所有文件和子目录")
                .functionName("file_list")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_FILE)
                .provider("builtin")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"directoryPath\":{\"type\":\"string\",\"description\":\"目录路径\"},\"pattern\":{\"type\":\"string\",\"description\":\"文件名匹配模式，例如：*.java，可选\"},\"recursive\":{\"type\":\"boolean\",\"description\":\"是否递归查找子目录，默认false\"}},\"required\":[\"directoryPath\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"files\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"path\":{\"type\":\"string\"},\"isDirectory\":{\"type\":\"boolean\"},\"size\":{\"type\":\"integer\"}}}},\"directoryPath\":{\"type\":\"string\"}}}")
                .version("2.0.0")
                .build();
    }

    public static ToolTemplate getEditFileTemplate() {
        return ToolTemplate.builder()
                .name("编辑文件")
                .description("编辑文件内容。替换模式支持三级匹配（精确 / 忽略缩进空白 / 模糊），"
                        + "命中不唯一时会报错并返回候选行号，此时请扩大 oldString 上下文后重试。"
                        + "建议替换前先用「阅读文件」确认真实内容。")
                .functionName("file_edit")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_FILE)
                .provider("builtin")
                .inputSchema("{\"type\":\"object\",\"properties\":{"
                        + "\"filePath\":{\"type\":\"string\",\"description\":\"文件完整路径\"},"
                        + "\"oldString\":{\"type\":\"string\",\"description\":\"要替换的旧文本，建议带上前后 1-2 行上下文以保证唯一\"},"
                        + "\"newString\":{\"type\":\"string\",\"description\":\"替换后的新文本\"},"
                        + "\"appendContent\":{\"type\":\"string\",\"description\":\"追加内容，仅 mode=append 时使用\"},"
                        + "\"mode\":{\"type\":\"string\",\"enum\":[\"replace\",\"append\"],\"description\":\"编辑模式，默认 replace\"},"
                        + "\"replaceAll\":{\"type\":\"boolean\",\"description\":\"oldString 命中多处时是否全部替换，默认 false（命中多处将报错）\"},"
                        + "\"fuzzyThreshold\":{\"type\":\"number\",\"description\":\"模糊匹配相似度阈值 0-1，默认 0.85，越小越宽松\"}"
                        + "},\"required\":[\"filePath\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{"
                        + "\"success\":{\"type\":\"boolean\"},"
                        + "\"level\":{\"type\":\"string\",\"description\":\"exact / exact-all / whitespace / fuzzy / ambiguous / none\"},"
                        + "\"message\":{\"type\":\"string\"},"
                        + "\"replacements\":{\"type\":\"integer\"},"
                        + "\"line\":{\"type\":\"integer\"},"
                        + "\"candidateLines\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"}},"
                        + "\"filePath\":{\"type\":\"string\"}}}")
                .version("2.1.0")
                .build();
    }

    public static ToolTemplate getDeleteFileTemplate() {
        return ToolTemplate.builder()
                .name("删除文件")
                .description("删除指定文件或目录")
                .functionName("file_delete")
                .toolType(ToolEntity.ToolType.FUNCTION)
                .category(ToolEntity.ToolCategory.BUILTIN_FILE)
                .provider("builtin")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"filePath\":{\"type\":\"string\",\"description\":\"文件或目录路径\"},\"recursive\":{\"type\":\"boolean\",\"description\":\"是否递归删除目录，默认false\"}},\"required\":[\"filePath\"]}")
                .outputSchema("{\"type\":\"object\",\"properties\":{\"success\":{\"type\":\"boolean\"},\"message\":{\"type\":\"string\"},\"filePath\":{\"type\":\"string\"}}}")
                .version("2.0.0")
                .build();
    }
}
