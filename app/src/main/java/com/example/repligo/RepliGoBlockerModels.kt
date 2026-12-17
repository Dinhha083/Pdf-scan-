package com.example.repligo

/**
 * Faithful Kotlin port of RepliGo Reader's blocker & render object hierarchy:
 * TextObj -> CharObj -> WordObj -> TextLineObj -> BlockObj -> ReflowBlockObj
 * plus PathColl and ImageColl.
 *
 * All coordinate integers are in RepliGo's internal 300 DPI top-left coordinate system.
 */
data class RgRect(
    var x: Int,
    var y: Int,
    var width: Int,
    var height: Int
) {
    val xEnd: Int get() = x + width
    val yEnd: Int get() = y + height
}

data class RgFontObj(
    val fontSize: Int,
    val color: Int,
    val isBold: Boolean,
    val isItalic: Boolean,
    val isSerif: Boolean,
    val isFilled: Boolean,
    val isStroked: Boolean,
    val textRenderMode: Int,
    val hasToUnicode: Boolean = true,
    val isCidFont: Boolean = true
) {
    val style: Int
        get() {
            var s = 0
            if (isBold) s = s or 1
            if (isItalic) s = s or 2
            if (isSerif) s = s or 4
            if (isFilled) s = s or 16
            if (isStroked) s = s or 32
            return s
        }
}

data class RgTextObj(
    val text: String,
    val glyphs: CharArray,
    val xyUserPts: IntArray, // [x0, baselineY0, x1, baselineY1, ...] in 300 DPI
    val userBBox: RgRect,
    val fontObj: RgFontObj,
    val direction: Int = 0,
    val wMode: Int = 0
)

data class RgCharObj(
    var xBegin: Int,
    var yBegin: Int,
    var xEnd: Int,
    var yEnd: Int,
    var baseline: Int,
    var unicodeValue: Char,
    var glyphValue: Char,
    var textObj: RgTextObj,
    var flags: Int = 0,
    var readingOrder: Int = 0,
    var reflowXBegin: Int = 0,
    var reflowYBegin: Int = 0,
    var reflowXEnd: Int = 0,
    var reflowYEnd: Int = 0
) {
    val fontSize: Int get() = textObj.fontObj.fontSize
}

class RgWordObj(
    var xBegin: Int,
    var yBegin: Int,
    var xEnd: Int,
    var yEnd: Int,
    var baseline: Int,
    var fontSize: Int
) {
    val chars = mutableListOf<RgCharObj>()

    fun addChar(ch: RgCharObj) {
        if (chars.isEmpty()) {
            xBegin = ch.xBegin
            yBegin = ch.yBegin
            xEnd = ch.xEnd
            yEnd = ch.yEnd
        } else {
            yBegin = minOf(yBegin, ch.yBegin)
            xEnd = ch.xEnd
            yEnd = maxOf(yEnd, ch.yEnd)
        }
        chars.add(ch)
    }

    fun asString(): String = buildString(chars.size) { chars.forEach { append(it.unicodeValue) } }
}

class RgTextLineObj(
    var xBegin: Int,
    var yBegin: Int,
    var xEnd: Int,
    var yEnd: Int,
    var baseline: Int,
    var layer: Int,
    var fontSize: Int,
    var direction: Int = 0,
    var wMode: Int = 0
) {
    val words = mutableListOf<RgWordObj>()
    var aboveTextLine: RgTextLineObj? = null
    var belowTextLine: RgTextLineObj? = null
    var bInBlock: Boolean = false

    fun addWord(word: RgWordObj) {
        if (words.isEmpty()) {
            xBegin = word.xBegin
            yBegin = word.yBegin
            xEnd = word.xEnd
            yEnd = word.yEnd
        } else {
            yBegin = minOf(yBegin, word.yBegin)
            xEnd = word.xEnd
            yEnd = maxOf(yEnd, word.yEnd)
        }
        words.add(word)
    }

    fun asString(): String = words.joinToString(" ") { it.asString() }
}

data class RgPathObj(
    val userBBox: RgRect,
    val color: Int = 0xFF000000.toInt(),
    val isFilled: Boolean = false,
    val numSegments: Int = 2
)

class RgPathColl(
    pathObj: RgPathObj,
    val bHorLine: Boolean,
    val bVertLine: Boolean,
    val layer: Int
) {
    val pathObjs = mutableListOf(pathObj)
    var xBegin: Int = pathObj.userBBox.x
    var yBegin: Int = pathObj.userBBox.y
    var xEnd: Int = pathObj.userBBox.xEnd
    var yEnd: Int = pathObj.userBBox.yEnd
    val width: Int get() = (xEnd - xBegin).coerceAtLeast(1)
    val height: Int get() = (yEnd - yBegin).coerceAtLeast(1)
    val area: Int get() = width * height
    val bFilled: Boolean = pathObj.isFilled && pathObj.numSegments <= 5
    var bInBlock: Boolean = false

    fun addPathObj(pathObj: RgPathObj) {
        pathObjs.add(pathObj)
        xBegin = minOf(xBegin, pathObj.userBBox.x)
        yBegin = minOf(yBegin, pathObj.userBBox.y)
        xEnd = maxOf(xEnd, pathObj.userBBox.xEnd)
        yEnd = maxOf(yEnd, pathObj.userBBox.yEnd)
    }
}

data class RgImageObj(
    val userBBox: RgRect,
    val name: String = ""
)

class RgImageColl(
    imageObj: RgImageObj,
    val layer: Int
) {
    val imageObjs = mutableListOf(imageObj)
    var xBegin: Int = imageObj.userBBox.x
    var yBegin: Int = imageObj.userBBox.y
    var xEnd: Int = imageObj.userBBox.xEnd
    var yEnd: Int = imageObj.userBBox.yEnd
    val width: Int get() = (xEnd - xBegin).coerceAtLeast(1)
    val height: Int get() = (yEnd - yBegin).coerceAtLeast(1)
    val area: Int get() = width * height

    fun addImageObj(imageObj: RgImageObj) {
        imageObjs.add(imageObj)
        xBegin = minOf(xBegin, imageObj.userBBox.x)
        yBegin = minOf(yBegin, imageObj.userBBox.y)
        xEnd = maxOf(xEnd, imageObj.userBBox.xEnd)
        yEnd = maxOf(yEnd, imageObj.userBBox.yEnd)
    }
}

class RgBlockObj(
    var xBegin: Int,
    var yBegin: Int,
    var xEnd: Int,
    var yEnd: Int,
    var layer: Int,
    var backgroundColor: Int,
    val type: Int,
    val direction: Int = 0,
    val wMode: Int = 0
) {
    val objs = mutableListOf<Any>()

    fun addTextLine(line: RgTextLineObj) {
        if (objs.isEmpty()) {
            xBegin = line.xBegin
            yBegin = line.yBegin
            xEnd = line.xEnd
            yEnd = line.yEnd
        } else {
            xBegin = minOf(xBegin, line.xBegin)
            yBegin = minOf(yBegin, line.yBegin)
            xEnd = maxOf(xEnd, line.xEnd)
            yEnd = maxOf(yEnd, line.yEnd)
        }
        line.bInBlock = true
        objs.add(line)
    }

    fun addObj(obj: Any) {
        objs.add(obj)
    }

    companion object {
        const val BLOCKTYPE_TEXT = 1
        const val BLOCKTYPE_GRAPHIC = 2
        const val BLOCKTYPE_TABLE = 3
        const val BLOCKTYPE_ANNOTATION = 4
    }
}

data class RgReflowTextLineObj(
    val text: String,
    val xBegin: Int,
    val yBegin: Int,
    val xEnd: Int,
    val yEnd: Int,
    val fontSize: Int,
    val isBold: Boolean,
    val isItalic: Boolean
)

class RgReflowBlockObj(
    val type: Int,
    var xBegin: Int = 0,
    var yBegin: Int = 0,
    var xEnd: Int = 0,
    var yEnd: Int = 0,
    var scaleNumerator: Int = 1,
    var scaleDenominator: Int = 1,
    var translateX: Int = 0,
    var translateY: Int = 0
) {
    val reflowLines = mutableListOf<RgReflowTextLineObj>()
    val tableLines = mutableListOf<RgTextLineObj>()
    val pathColls = mutableListOf<RgPathColl>()
    val imageColls = mutableListOf<RgImageColl>()

    fun addReflowTextLine(line: RgReflowTextLineObj) {
        if (reflowLines.isEmpty()) {
            xBegin = line.xBegin
            yBegin = line.yBegin
            xEnd = line.xEnd
            yEnd = line.yEnd
        } else {
            xBegin = minOf(xBegin, line.xBegin)
            yBegin = minOf(yBegin, line.yBegin)
            xEnd = maxOf(xEnd, line.xEnd)
            yEnd = maxOf(yEnd, line.yEnd)
        }
        reflowLines.add(line)
    }
}
