package com.abzooz.stickerstudio

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

val BlobGradient = Brush.linearGradient(
    colors = listOf(
        Color(0xFFC36BFF),
        Color(0xFF8A35FF),
        Color(0xFF4935F5),
        Color(0xFF48A0FF)
    )
)

val TealGradient = Brush.linearGradient(
    colors = listOf(
        Color(0xFF00C4A7),
        Color(0xFF0084C7)
    )
)

val DarkGlassBackground = Color(0xD9120F0A)
val CardGlassBackground = Color(0xB80E121A)

val Blob2Shape: Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(0.9801f * w, 0.5149f * h)
            cubicTo(0.9901f * w, 0.5312f * h, 0.9990f * w, 0.5498f * h, 1.0000f * w, 0.5669f * h)
            cubicTo(1.0010f * w, 0.5839f * h, 0.9960f * w, 0.6021f * h, 0.9860f * w, 0.6171f * h)
            cubicTo(0.9760f * w, 0.6321f * h, 0.9579f * w, 0.6458f * h, 0.9403f * w, 0.6570f * h)
            cubicTo(0.9226f * w, 0.6681f * h, 0.8988f * w, 0.6760f * h, 0.8800f * w, 0.6840f * h)
            cubicTo(0.8612f * w, 0.6921f * h, 0.8413f * w, 0.6971f * h, 0.8274f * w, 0.7052f * h)
            cubicTo(0.8136f * w, 0.7133f * h, 0.8036f * w, 0.7209f * h, 0.7970f * w, 0.7325f * h)
            cubicTo(0.7904f * w, 0.7441f * h, 0.7897f * w, 0.7585f * h, 0.7880f * w, 0.7749f * h)
            cubicTo(0.7863f * w, 0.7912f * h, 0.7888f * w, 0.8118f * h, 0.7870f * w, 0.8307f * h)
            cubicTo(0.7852f * w, 0.8495f * h, 0.7836f * w, 0.8711f * h, 0.7773f * w, 0.8879f * h)
            cubicTo(0.7710f * w, 0.9047f * h, 0.7615f * w, 0.9207f * h, 0.7494f * w, 0.9315f * h)
            cubicTo(0.7374f * w, 0.9424f * h, 0.7210f * w, 0.9489f * h, 0.7051f * w, 0.9531f * h)
            cubicTo(0.6891f * w, 0.9573f * h, 0.6704f * w, 0.9563f * h, 0.6535f * w, 0.9566f * h)
            cubicTo(0.6367f * w, 0.9568f * h, 0.6196f * w, 0.9542f * h, 0.6038f * w, 0.9549f * h)
            cubicTo(0.5881f * w, 0.9556f * h, 0.5736f * w, 0.9571f * h, 0.5589f * w, 0.9608f * h)
            cubicTo(0.5442f * w, 0.9646f * h, 0.5304f * w, 0.9716f * h, 0.5155f * w, 0.9773f * h)
            cubicTo(0.5007f * w, 0.9831f * h, 0.4854f * w, 0.9916f * h, 0.4698f * w, 0.9953f * h)
            cubicTo(0.4541f * w, 0.9991f * h, 0.4373f * w, 1.0023f * h, 0.4218f * w, 1.0000f * h)
            cubicTo(0.4062f * w, 0.9977f * h, 0.3903f * w, 0.9910f * h, 0.3765f * w, 0.9816f * h)
            cubicTo(0.3628f * w, 0.9721f * h, 0.3504f * w, 0.9568f * h, 0.3393f * w, 0.9431f * h)
            cubicTo(0.3282f * w, 0.9294f * h, 0.3196f * w, 0.9119f * h, 0.3098f * w, 0.8993f * h)
            cubicTo(0.3000f * w, 0.8867f * h, 0.2919f * w, 0.8747f * h, 0.2804f * w, 0.8676f * h)
            cubicTo(0.2688f * w, 0.8605f * h, 0.2563f * w, 0.8578f * h, 0.2403f * w, 0.8567f * h)
            cubicTo(0.2244f * w, 0.8556f * h, 0.2047f * w, 0.8597f * h, 0.1845f * w, 0.8609f * h)
            cubicTo(0.1642f * w, 0.8622f * h, 0.1397f * w, 0.8660f * h, 0.1189f * w, 0.8642f * h)
            cubicTo(0.0980f * w, 0.8624f * h, 0.0754f * w, 0.8588f * h, 0.0595f * w, 0.8501f * h)
            cubicTo(0.0436f * w, 0.8413f * h, 0.0303f * w, 0.8276f * h, 0.0234f * w, 0.8118f * h)
            cubicTo(0.0165f * w, 0.7960f * h, 0.0160f * w, 0.7749f * h, 0.0180f * w, 0.7553f * h)
            cubicTo(0.0201f * w, 0.7356f * h, 0.0291f * w, 0.7132f * h, 0.0357f * w, 0.6939f * h)
            cubicTo(0.0424f * w, 0.6745f * h, 0.0528f * w, 0.6558f * h, 0.0579f * w, 0.6393f * h)
            cubicTo(0.0629f * w, 0.6228f * h, 0.0668f * w, 0.6087f * h, 0.0660f * w, 0.5948f * h)
            cubicTo(0.0652f * w, 0.5809f * h, 0.0596f * w, 0.5691f * h, 0.0530f * w, 0.5557f * h)
            cubicTo(0.0465f * w, 0.5424f * h, 0.0349f * w, 0.5293f * h, 0.0268f * w, 0.5149f * h)
            cubicTo(0.0187f * w, 0.5005f * h, 0.0087f * w, 0.4847f * h, 0.0043f * w, 0.4692f * h)
            cubicTo(-0.0002f * w, 0.4537f * h, -0.0021f * w, 0.4370f * h, 0.0000f * w, 0.4219f * h)
            cubicTo(0.0021f * w, 0.4067f * h, 0.0093f * w, 0.3918f * h, 0.0170f * w, 0.3781f * h)
            cubicTo(0.0246f * w, 0.3645f * h, 0.0366f * w, 0.3525f * h, 0.0459f * w, 0.3401f * h)
            cubicTo(0.0552f * w, 0.3277f * h, 0.0656f * w, 0.3167f * h, 0.0729f * w, 0.3037f * h)
            cubicTo(0.0802f * w, 0.2907f * h, 0.0852f * w, 0.2773f * h, 0.0896f * w, 0.2620f * h)
            cubicTo(0.0939f * w, 0.2467f * h, 0.0951f * w, 0.2290f * h, 0.0990f * w, 0.2120f * h)
            cubicTo(0.1029f * w, 0.1949f * h, 0.1056f * w, 0.1753f * h, 0.1129f * w, 0.1596f * h)
            cubicTo(0.1201f * w, 0.1439f * h, 0.1296f * w, 0.1280f * h, 0.1426f * w, 0.1180f * h)
            cubicTo(0.1556f * w, 0.1079f * h, 0.1730f * w, 0.1014f * h, 0.1909f * w, 0.0994f * h)
            cubicTo(0.2088f * w, 0.0974f * h, 0.2307f * w, 0.1016f * h, 0.2503f * w, 0.1060f * h)
            cubicTo(0.2698f * w, 0.1105f * h, 0.2905f * w, 0.1206f * h, 0.3081f * w, 0.1262f * h)
            cubicTo(0.3256f * w, 0.1319f * h, 0.3414f * w, 0.1392f * h, 0.3555f * w, 0.1398f * h)
            cubicTo(0.3696f * w, 0.1405f * h, 0.3808f * w, 0.1377f * h, 0.3929f * w, 0.1301f * h)
            cubicTo(0.4050f * w, 0.1225f * h, 0.4153f * w, 0.1083f * h, 0.4282f * w, 0.0943f * h)
            cubicTo(0.4410f * w, 0.0804f * h, 0.4545f * w, 0.0606f * h, 0.4698f * w, 0.0463f * h)
            cubicTo(0.4850f * w, 0.0321f * h, 0.5027f * w, 0.0165f * h, 0.5198f * w, 0.0087f * h)
            cubicTo(0.5370f * w, 0.0010f * h, 0.5561f * w, -0.0025f * h, 0.5726f * w, 0.0000f * h)
            cubicTo(0.5892f * w, 0.0025f * h, 0.6056f * w, 0.0124f * h, 0.6194f * w, 0.0239f * h)
            cubicTo(0.6331f * w, 0.0354f * h, 0.6446f * w, 0.0536f * h, 0.6553f * w, 0.0690f * h)
            cubicTo(0.6660f * w, 0.0844f * h, 0.6741f * w, 0.1026f * h, 0.6837f * w, 0.1165f * h)
            cubicTo(0.6933f * w, 0.1304f * h, 0.7020f * w, 0.1427f * h, 0.7130f * w, 0.1525f * h)
            cubicTo(0.7241f * w, 0.1622f * h, 0.7366f * w, 0.1683f * h, 0.7499f * w, 0.1751f * h)
            cubicTo(0.7632f * w, 0.1818f * h, 0.7791f * w, 0.1859f * h, 0.7930f * w, 0.1931f * h)
            cubicTo(0.8068f * w, 0.2003f * h, 0.8219f * w, 0.2078f * h, 0.8329f * w, 0.2182f * h)
            cubicTo(0.8440f * w, 0.2286f * h, 0.8533f * w, 0.2417f * h, 0.8593f * w, 0.2558f * h)
            cubicTo(0.8653f * w, 0.2698f * h, 0.8672f * w, 0.2868f * h, 0.8689f * w, 0.3025f * h)
            cubicTo(0.8707f * w, 0.3182f * h, 0.8685f * w, 0.3350f * h, 0.8698f * w, 0.3499f * h)
            cubicTo(0.8711f * w, 0.3648f * h, 0.8715f * w, 0.3787f * h, 0.8766f * w, 0.3920f * h)
            cubicTo(0.8817f * w, 0.4053f * h, 0.8899f * w, 0.4168f * h, 0.9005f * w, 0.4296f * h)
            cubicTo(0.9110f * w, 0.4424f * h, 0.9268f * w, 0.4546f * h, 0.9400f * w, 0.4688f * h)
            cubicTo(0.9533f * w, 0.4830f * h, 0.9701f * w, 0.4985f * h, 0.9801f * w, 0.5149f * h)
            close()
        }
        return Outline.Generic(path)
    }
}
