package id.nathanapple.carmirror

import org.junit.Assert.assertEquals
import org.junit.Test

class FitInsideTest {
    private val car = Size(1280, 720)

    @Test fun portraitPhoneFillsHeight() = assertEquals(Size(324, 720), fitInside(Size(1080, 2400), car))
    @Test fun landscapePhoneFillsWidth() = assertEquals(Size(1280, 576), fitInside(Size(2400, 1080), car))
    @Test fun sameShapeFillsScreen() = assertEquals(car, fitInside(Size(1920, 1080), car))
    @Test fun portraitCar() = assertEquals(Size(720, 324), fitInside(Size(2400, 1080), Size(720, 1280)))
    @Test fun touchMapsToPhonePixels() {
        val phone = Size(1080, 2400)
        assertEquals(Pair(540f, 1200f), mapTouch(162f, 360f, Size(324, 720), phone))
        assertEquals(Pair(1079f, 0f), mapTouch(400f, -5f, Size(324, 720), phone))
    }

    @Test fun unknownContentUsesWholeScreen() = assertEquals(car, fitInside(Size(0, 0), car))
}
