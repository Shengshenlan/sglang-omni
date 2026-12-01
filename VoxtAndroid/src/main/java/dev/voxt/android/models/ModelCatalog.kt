package dev.voxt.android.models

object ModelCatalog {
    private const val ASR_ROOT = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01/resolve/763e4e5169ede1a08c65ee03b20ee6adb797ad0a"
    private const val PUNCTUATION_ROOT = "https://huggingface.co/csukuangfj/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12/resolve/432aeba669265e7aeb06b9359753419683b38597"

    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "asr.zipformer-small-zh-int8-20250401",
            displayName = "轻量中文听写",
            languages = listOf("zh"),
            kind = ModelKind.ASR,
            quantization = "INT8",
            files = listOf(
                ModelFile("model.int8.onnx", 26_342_340, "68c9c943840f7d9cf3e8a4970ba50f404feb5277f611fa82b7e72267786fa84a", "$ASR_ROOT/model.int8.onnx"),
                ModelFile("tokens.txt", 13_366, "6fed8c6c248516f38e7faa19404b57413e8ce259f1cbc1fa4aebc86eac32fdfd", "$ASR_ROOT/tokens.txt"),
            ),
            bundled = true,
            recommended = true,
            recommendation = "中文离线流式听写 · 适合日常输入",
            licenseUrl = "https://huggingface.co/csukuangfj/icefall-streaming-zipformer-small-ctc-zh-2025-04-01",
        ),
        ModelSpec(
            id = "punctuation.ct-transformer-zh-en-20240412",
            displayName = "中英文标点",
            languages = listOf("zh", "en"),
            kind = ModelKind.PUNCTUATION,
            quantization = "FP32",
            files = listOf(
                ModelFile("model.onnx", 294_372_519, "e93593a6dbd69a07f8734ef269dbe861a379755f8d1c8354719432116f2c44bd", "$PUNCTUATION_ROOT/model.onnx"),
                ModelFile("tokens.json", 4_207_480, "c960ab87bccea4aa15cf49a59f71973c2c330b46668048cd8da253749ec71ee3", "$PUNCTUATION_ROOT/tokens.json"),
            ),
            recommendation = "可选标点恢复 · 约 285 MiB，低内存设备请先验证内存预算",
            licenseUrl = "https://modelscope.cn/models/iic/punc_ct-transformer_zh-cn-common-vocab272727-pytorch/summary",
        ),
    )

    fun find(id: String): ModelSpec? = models.find { it.id == id }
}
