package com.example.repligo

import kotlin.math.abs

/**
 * Exact simulation of RepliGo Reader's `Blocker.java` pipeline in 300 DPI user space:
 * 1. addTextObj / addPath / addImage
 * 2. mergeTextLines()
 * 3. fixUpWordsInTextLine() (maxDiff = fontSize / 7)
 * 4. findParagraphs() (vertical spacing, indent, bulleted list, dot leader)
 * 5. findTables() (horiz >= 2, vert >= 2, total > 5, width > 175, height > 100)
 * 6. makeTextBlockObjs()
 * 7. findGraphics() (width > 150, height > 150, bHasHiddenText overlap suppression)
 * 8. sortBlocks() (column histogram + vertical ordering)
 * 9. makeReflowBlocks() (adaptive phone-width wrapping & proportional scaling for tables/graphics)
 */
class RepliGoBlockerEngine(
    val pageWidth: Int,
    val pageHeight: Int
) {
    private var layerCount = 0
    var bHasHiddenText: Boolean = false
        private set

    val textLines = mutableListOf<RgTextLineObj>()
    val pathColls = mutableListOf<RgPathColl>()
    val imageColls = mutableListOf<RgImageColl>()
    val blocks = mutableListOf<RgBlockObj>()
    val reflowBlocks = mutableListOf<RgReflowBlockObj>()

    private var curTextLine: RgTextLineObj? = null
    private var curWord: RgWordObj? = null
    private var lastTextObj: RgTextObj? = null
    private var readingOrderCounter = 0

    fun addTextObj(textObj: RgTextObj) {
        val len = minOf(textObj.text.length, textObj.glyphs.size)
        if (len <= 0) return

        // Exact RepliGo duplicate-text-object check (Blocker.java line 163)
        val prev = lastTextObj
        if (prev != null && prev.text.isNotEmpty() && textObj.text[0] == prev.text[0]) {
            val offset = maxOf(prev.userBBox.height / 16, 4)
            if (abs(textObj.userBBox.x - prev.userBBox.x) <= offset &&
                abs(textObj.userBBox.y - prev.userBBox.y) <= offset &&
                abs(textObj.userBBox.width - prev.userBBox.width) <= 2 &&
                abs(textObj.userBBox.height - prev.userBBox.height) <= 2
            ) {
                return
            }
        }
        lastTextObj = textObj

        // Blocker.java line 199: bHasHiddenText |= ((style & 48) == 0)
        bHasHiddenText = bHasHiddenText || ((textObj.fontObj.style and 48) == 0)

        val fontSize = textObj.fontObj.fontSize.coerceAtLeast(1)
        val xyPts = textObj.xyUserPts
        val charWidths = IntArray(len)
        val charSpacing = IntArray(len)
        var minSpaceWidth = fontSize / 5
        var lastX = curWord?.xEnd ?: xyPts[0]
        var numberSpaces = 0
        var smallDistCount = 0
        var maxDist = 0
        val smallThreshold = fontSize / 8

        for (i in 0 until len) {
            val xyIdx = i * 2
            val cw = if (i < len - 1) {
                (xyPts[xyIdx + 2] - xyPts[xyIdx]).coerceAtLeast(1)
            } else {
                ((textObj.userBBox.x + textObj.userBBox.width) - xyPts[xyIdx]).coerceAtLeast(fontSize / 2)
            }
            charWidths[i] = cw
            val sp = xyPts[xyIdx] - lastX
            charSpacing[i] = sp
            lastX = xyPts[xyIdx] + cw
            if (textObj.text[i] == ' ') numberSpaces++
            if (sp > maxDist) maxDist = sp
            if (sp < smallThreshold && i > 0) smallDistCount++
        }

        val avgWordSize = if (numberSpaces > 0) len / numberSpaces else len
        if (avgWordSize >= 8 && (maxDist <= minSpaceWidth + 1 || smallDistCount > (len * 2) / 3)) {
            minSpaceWidth = fontSize / 7
        }
        val bAddSpaces = numberSpaces == 0 || avgWordSize >= 8

        var bNewWord = false
        for (i in 0 until len) {
            val xyIdx = i * 2
            if ((bAddSpaces || i == 0) && charSpacing[i] >= minSpaceWidth &&
                (i == len - 1 || charSpacing[i + 1] + charSpacing[i] > minSpaceWidth)
            ) {
                bNewWord = true
            }
            addChar(
                x = xyPts[xyIdx],
                y = xyPts[xyIdx + 1] - fontSize,
                dx = charWidths[i],
                dy = (fontSize * 4) / 3,
                c = textObj.text[i],
                glyph = textObj.glyphs[i],
                textObj = textObj,
                bNewWord = bNewWord
            )
            bNewWord = false
        }
    }

    private fun addChar(
        x: Int,
        y: Int,
        dx: Int,
        dy: Int,
        c: Char,
        glyph: Char,
        textObj: RgTextObj,
        bNewWord: Boolean
    ) {
        val fontSize = textObj.fontObj.fontSize.coerceAtLeast(1)
        if (c == ' ') {
            curWord = null
            return
        }
        var bNewTextLine = false
        val line = curTextLine
        if (line == null) {
            bNewTextLine = true
        } else {
            if (y > line.yEnd - 2 || y + dy < line.yBegin + 2 || line.wMode != 0) {
                bNewTextLine = true
            } else if (x + dx < line.xEnd) {
                val lastCharX = line.words.lastOrNull()?.chars?.lastOrNull()?.xBegin ?: line.xEnd
                if (x + dx < lastCharX) {
                    bNewTextLine = true
                }
            } else if (x > line.xEnd + 150) {
                val base = textObj.xyUserPts[1]
                if (base != line.baseline) {
                    bNewTextLine = true
                }
            }
        }

        if (bNewTextLine) {
            val baseline = textObj.xyUserPts[1]
            val newLine = RgTextLineObj(
                xBegin = x,
                yBegin = y,
                xEnd = x + dx,
                yEnd = y + dy,
                baseline = baseline,
                layer = layerCount++,
                fontSize = fontSize,
                direction = textObj.direction,
                wMode = textObj.wMode
            )
            textLines.add(newLine)
            curTextLine = newLine
            curWord = null
        }

        val activeLine = curTextLine!!
        if (curWord == null || bNewWord) {
            val word = RgWordObj(x, y, x + dx, y + dy, y + dy, fontSize)
            activeLine.addWord(word)
            curWord = word
        }
        val activeWord = curWord!!
        activeWord.addChar(
            RgCharObj(
                xBegin = x,
                yBegin = y,
                xEnd = x + dx,
                yEnd = y + dy,
                baseline = y + dy,
                unicodeValue = c,
                glyphValue = glyph,
                textObj = textObj,
                readingOrder = readingOrderCounter++
            )
        )
        activeLine.xEnd = activeWord.xEnd
        activeLine.yBegin = minOf(activeLine.yBegin, activeWord.yBegin)
        activeLine.yEnd = maxOf(activeLine.yEnd, activeWord.yEnd)
    }

    fun addPath(pathObj: RgPathObj) {
        val width = pathObj.userBBox.width.coerceAtLeast(1)
        val height = pathObj.userBBox.height.coerceAtLeast(1)
        val xBegin = pathObj.userBBox.x
        val yBegin = pathObj.userBBox.y

        var bHorLine = false
        var bVertLine = false
        if (height < MEDSPACEPAD) {
            val aspect = (height * 100) / width
            if (aspect <= 34 && yBegin in 0 until pageHeight) bHorLine = true
        }
        if (width < MEDSPACEPAD) {
            val aspect = (width * 100) / height
            if (aspect <= 34 && xBegin in 0 until pageWidth) bVertLine = true
        }

        if (bHorLine) {
            val existing = pathColls.lastOrNull {
                it.bHorLine && abs(it.yBegin - yBegin) <= 2 &&
                    it.xEnd + MEDSPACEPAD >= xBegin && it.xBegin - MEDSPACEPAD < xBegin + width
            }
            if (existing != null) {
                existing.xBegin = minOf(existing.xBegin, xBegin)
                existing.xEnd = maxOf(existing.xEnd, xBegin + width)
                existing.pathObjs.add(pathObj)
                return
            }
        } else if (bVertLine) {
            val existing = pathColls.lastOrNull {
                it.bVertLine && abs(it.xBegin - xBegin) <= 2 &&
                    it.yEnd + MEDSPACEPAD >= yBegin && it.yBegin - MEDSPACEPAD < yBegin + height
            }
            if (existing != null) {
                existing.yBegin = minOf(existing.yBegin, yBegin)
                existing.yEnd = maxOf(existing.yEnd, yBegin + height)
                existing.pathObjs.add(pathObj)
                return
            }
        }
        pathColls.add(RgPathColl(pathObj, bHorLine, bVertLine, layerCount++))
    }

    fun addImage(imageObj: RgImageObj) {
        val last = imageColls.lastOrNull()
        if (last != null) {
            val b = imageObj.userBBox
            val inside = b.x >= last.xBegin && b.y >= last.yBegin && b.xEnd <= last.xEnd && b.yEnd <= last.yEnd
            if (inside) {
                last.addImageObj(imageObj)
                return
            }
            if (b.x < last.xEnd && b.y < last.yEnd && b.xEnd > last.xBegin && b.yEnd > last.yBegin) {
                val ix = minOf(b.xEnd, last.xEnd) - maxOf(b.x, last.xBegin)
                val iy = minOf(b.yEnd, last.yEnd) - maxOf(b.y, last.yBegin)
                val ratio = (ix * iy).toFloat() / last.area.coerceAtLeast(1)
                if (ratio > 0.5f && ratio < 1.5f) {
                    last.addImageObj(imageObj)
                    return
                }
            }
        }
        imageColls.add(RgImageColl(imageObj, layerCount++))
    }

    fun makeBlocks() {
        mergeTextLines()
        fixUpWordsInTextLine()
        findParagraphs()
        findTables()
        makeTextBlockObjs()
        findGraphics()
        sortBlocks()
    }

    private fun mergeTextLines() {
        var i = 0
        while (i < textLines.size) {
            val l1 = textLines[i]
            val maxSpacing = l1.fontSize
            var closestSpacing = maxSpacing + 1
            var closest: RgTextLineObj? = null
            for (l2 in textLines) {
                if (l2 === l1) continue
                var merge = true
                if (l2.yBegin > l1.yEnd || l2.yEnd < l1.yBegin) {
                    merge = false
                } else if (l2.xBegin < l1.xEnd - 20) {
                    merge = false
                } else if (l2.xBegin - l1.xEnd > maxSpacing) {
                    merge = false
                }
                if (merge && (closest == null || l2.xBegin - l1.xEnd < closestSpacing)) {
                    closest = l2
                    closestSpacing = l2.xBegin - l1.xEnd
                }
            }
            if (closest != null) {
                l1.xBegin = minOf(l1.xBegin, closest.xBegin)
                l1.yBegin = minOf(l1.yBegin, closest.yBegin)
                l1.xEnd = maxOf(l1.xEnd, closest.xEnd)
                l1.yEnd = maxOf(l1.yEnd, closest.yEnd)
                l1.words.addAll(closest.words)
                textLines.remove(closest)
            } else {
                i++
            }
        }
    }

    private fun fixUpWordsInTextLine() {
        for (line in textLines) {
            var count = 20
            var done = false
            while (!done && count > 0) {
                count--
                done = true
                var idx = 0
                while (idx < line.words.size - 1) {
                    val word = line.words[idx]
                    val next = line.words[idx + 1]
                    val maxDiff = word.fontSize / 7
                    if (next.xBegin - word.xEnd <= maxDiff &&
                        abs(word.baseline - next.baseline) <= maxDiff &&
                        abs(word.fontSize - next.fontSize) <= maxDiff
                    ) {
                        if (next.xBegin >= word.xBegin) {
                            word.xEnd = next.xEnd
                            word.yBegin = minOf(word.yBegin, next.yBegin)
                            word.yEnd = maxOf(word.yEnd, next.yEnd)
                            word.chars.addAll(next.chars)
                            line.words.removeAt(idx + 1)
                        } else {
                            line.words[idx] = next
                            line.words[idx + 1] = word
                            done = false
                        }
                    } else {
                        idx++
                    }
                }
            }
        }
    }

    private fun findParagraphs() {
        for (l1 in textLines) {
            var closestAbove: RgTextLineObj? = null
            var closestBelow: RgTextLineObj? = null
            var distAbove = 101
            var distBelow = 101
            for (l2 in textLines) {
                if (l1 === l2) continue
                if (l2.xBegin < l1.xEnd && l2.xEnd > l1.xBegin) {
                    if (l2.yBegin < l1.yBegin) {
                        val d = l1.yBegin - l2.yBegin
                        if (d < distAbove) {
                            distAbove = d
                            closestAbove = l2
                        }
                    } else {
                        val d = l2.yBegin - l1.yBegin
                        if (d < distBelow) {
                            distBelow = d
                            closestBelow = l2
                        }
                    }
                }
            }
            l1.aboveTextLine = closestAbove
            l1.belowTextLine = closestBelow
        }

        for (l in textLines) {
            if (l.aboveTextLine?.belowTextLine !== l) l.aboveTextLine = null
            if (l.belowTextLine?.aboveTextLine !== l) l.belowTextLine = null
        }

        for (l in textLines) {
            val above = l.aboveTextLine
            val below = l.belowTextLine
            if (above != null && below != null) {
                val da = l.yBegin - above.yBegin
                val db = below.yBegin - l.yBegin
                if (da > db + db / 4) {
                    above.belowTextLine = null
                    l.aboveTextLine = null
                }
                if (db > da + da / 4) {
                    below.aboveTextLine = null
                    l.belowTextLine = null
                }
            }
        }

        for (l in textLines) {
            val above = l.aboveTextLine
            if (above != null && isBulleted(l)) {
                above.belowTextLine = null
                l.aboveTextLine = null
            }
            if ((l.aboveTextLine != null || l.belowTextLine != null) && isDotLeader(l)) {
                l.aboveTextLine?.belowTextLine = null
                l.aboveTextLine = null
                l.belowTextLine?.aboveTextLine = null
                l.belowTextLine = null
            }
        }

        // Paragraph indentation & line width unlinking (Blocker.java lines 848-903)
        for (head in textLines) {
            var found = true
            while (found) {
                found = false
                if (head.aboveTextLine == null && head.belowTextLine != null) {
                    val infoList = mutableListOf<RgTextLineObj>()
                    var cur: RgTextLineObj? = head
                    while (cur != null) {
                        infoList.add(cur)
                        cur = cur.belowTextLine
                    }
                    for (idx in 1 until infoList.size) {
                        val prevLine = infoList[idx - 1]
                        val curLine = infoList[idx]
                        val leftWordWidth = curLine.words.firstOrNull()?.let { it.xEnd - it.xBegin } ?: 0
                        val prevRightFromBelow = curLine.xEnd - prevLine.xEnd
                        val prevRightFromAbove = prevLine.aboveTextLine?.let { it.xEnd - prevLine.xEnd } ?: prevRightFromBelow
                        val minRightSpace = minOf(prevRightFromAbove, prevRightFromBelow)
                        val curLeftFromAbove = curLine.xBegin - prevLine.xBegin
                        val curLeftFromBelow = curLine.belowTextLine?.let { curLine.xBegin - it.xBegin } ?: curLeftFromAbove
                        val unlink = when {
                            idx == 1 && prevRightFromBelow > leftWordWidth + 20 -> true
                            idx > 1 && minRightSpace > leftWordWidth + 20 -> true
                            curLeftFromAbove > MEDSPACEPAD && curLeftFromBelow > MEDSPACEPAD -> true
                            else -> false
                        }
                        if (unlink) {
                            found = true
                            curLine.aboveTextLine = null
                            prevLine.belowTextLine = null
                        }
                    }
                }
            }
        }
    }

    /**
     * Exact port of Blocker.findTables() (lines 2277-2351).
     */
    private fun findTables() {
        for (pathColl in pathColls) {
            if (pathColl.bVertLine && !pathColl.bInBlock) {
                var xMin = pathColl.xBegin
                var yMin = pathColl.yBegin
                var xMax = pathColl.xEnd
                var yMax = pathColl.yEnd
                var numVert = 1
                var numHor = 0
                var done = false
                while (!done) {
                    done = true
                    numVert = 1
                    numHor = 0
                    for (other in pathColls) {
                        if (!other.bInBlock && (other.bHorLine || other.bVertLine) && other !== pathColl) {
                            if (other.xBegin <= xMax + TABLEPAD &&
                                other.yBegin <= yMax + TABLEPAD &&
                                other.xEnd >= xMin - TABLEPAD &&
                                other.yEnd >= yMin - TABLEPAD
                            ) {
                                if (other.xBegin < xMin) { xMin = other.xBegin; done = false }
                                if (other.yBegin < yMin) { yMin = other.yBegin; done = false }
                                if (other.xEnd > xMax) { xMax = other.xEnd; done = false }
                                if (other.yEnd > yMax) { yMax = other.yEnd; done = false }
                                if (other.bHorLine) numHor++ else numVert++
                            }
                        }
                    }
                }
                if (numHor >= 2 && numVert >= 2 && numHor + numVert > 5 &&
                    (xMax - xMin) > 175 && (yMax - yMin) > 100
                ) {
                    val block = RgBlockObj(xMin, yMin, xMax, yMax, pathColl.layer, -1, RgBlockObj.BLOCKTYPE_TABLE)
                    blocks.add(block)
                    for (pc in pathColls) {
                        if (pc.xBegin >= xMin && pc.yBegin >= yMin && pc.xEnd <= xMax && pc.yEnd <= yMax && !pc.bInBlock) {
                            block.addObj(pc)
                            pc.bInBlock = true
                        }
                    }
                    for (tl in textLines) {
                        if (tl.xBegin >= xMin - TABLEPAD && tl.baseline >= yMin &&
                            tl.xEnd <= xMax + TABLEPAD && tl.baseline <= yMax + TABLEPAD && !tl.bInBlock
                        ) {
                            tl.aboveTextLine?.belowTextLine = null
                            tl.aboveTextLine = null
                            tl.belowTextLine?.aboveTextLine = null
                            tl.belowTextLine = null
                            block.addObj(tl)
                            tl.bInBlock = true
                        }
                    }
                }
            }
        }
    }

    private fun makeTextBlockObjs() {
        for (l in textLines) {
            if (l.aboveTextLine == null && !l.bInBlock) {
                val block = RgBlockObj(l.xBegin, l.yBegin, l.xEnd, l.yEnd, l.layer, -1, RgBlockObj.BLOCKTYPE_TEXT)
                blocks.add(block)
                var cur: RgTextLineObj? = l
                while (cur != null) {
                    block.addTextLine(cur)
                    cur = cur.belowTextLine
                }
            }
        }
    }

    /**
     * Exact port of Blocker.findGraphics() (lines 2132-2161).
     */
    private fun findGraphics() {
        for (ic in imageColls) {
            if (ic.width > 150 && ic.height > 150) {
                var bAdd = true
                if (bHasHiddenText) {
                    for (block in blocks) {
                        if (!bAdd) break
                        if (block.type == RgBlockObj.BLOCKTYPE_TEXT &&
                            ic.xEnd > block.xBegin && ic.xBegin < block.xEnd &&
                            ic.yEnd > block.yBegin && ic.yBegin < block.yEnd
                        ) {
                            for (obj in block.objs) {
                                if (obj is RgTextLineObj) {
                                    val firstStyle = obj.words.firstOrNull()?.chars?.firstOrNull()?.textObj?.fontObj?.style ?: 0
                                    if ((firstStyle and 48) == 0) {
                                        bAdd = false
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
                if (bAdd) {
                    val block = RgBlockObj(ic.xBegin, ic.yBegin, ic.xEnd, ic.yEnd, ic.layer, -1, RgBlockObj.BLOCKTYPE_GRAPHIC)
                    block.addObj(ic)
                    blocks.add(block)
                }
            }
        }
    }

    private fun sortBlocks() {
        if (blocks.size <= 1) return
        blocks.sortBy { it.layer }
        // Column histogram split matching Blocker.sortBlocks()
        val numCols = ((pageWidth + MEDSPACEPAD - 1) / MEDSPACEPAD).coerceAtLeast(1)
        val histogram = IntArray(numCols)
        for (b in blocks) {
            if (b.type == RgBlockObj.BLOCKTYPE_TEXT) {
                val nLines = b.objs.count { it is RgTextLineObj }
                if (nLines > 0) {
                    val s1 = maxOf(b.xBegin - 150, 0) / MEDSPACEPAD
                    val e1 = (b.xBegin / MEDSPACEPAD).coerceAtMost(numCols - 1)
                    for (j in s1 until e1) histogram[j] += nLines
                    val s2 = (b.xEnd / MEDSPACEPAD).coerceAtLeast(0).coerceAtMost(numCols - 1)
                    val e2 = (minOf(b.xEnd + 150, pageWidth) / MEDSPACEPAD).coerceAtMost(numCols)
                    for (j in s2 until e2) histogram[j] += nLines
                }
            }
        }
        var max = 10
        var maxLoc1 = 0
        for (j in 0 until numCols) {
            if (histogram[j] > max) {
                max = histogram[j]
                maxLoc1 = j
            }
        }
        val gutterX = maxLoc1 * MEDSPACEPAD
        repeat(10) {
            for (i in 1 until blocks.size) {
                val b4 = blocks[i]
                for (j in 0 until i) {
                    val b5 = blocks[j]
                    if (gutterX > 0 && b4.xEnd - MEDSPACEPAD <= gutterX && b5.xBegin >= gutterX) {
                        blocks.removeAt(i)
                        blocks.add(j, b4)
                        break
                    }
                    if (b4.yBegin < b5.yBegin && b4.xBegin < b5.xEnd && b4.xEnd > b5.xBegin) {
                        blocks.removeAt(i)
                        blocks.add(j, b4)
                        break
                    }
                }
            }
        }
    }

    /**
     * Simulates RepliGo's `makeReflowBlocks` to verify that text lines flow and wrap dynamically
     * when screen width or font scale changes, while tables and graphics scale proportionally.
     */
    fun makeReflowBlocks(viewportWidthPx: Int, marginPx: Int = 24, fontScale: Float = 1.0f): List<RgReflowBlockObj> {
        reflowBlocks.clear()
        val marginedWidth = (viewportWidthPx - 2 * marginPx).coerceAtLeast(120)
        var outCurY = marginPx
        val blockSpacing = (24 * fontScale).toInt().coerceAtLeast(12)

        for (block in blocks) {
            if (block.type == RgBlockObj.BLOCKTYPE_TEXT) {
                val rb = RgReflowBlockObj(RgBlockObj.BLOCKTYPE_TEXT)
                var lineBuffer = StringBuilder()
                var curX = marginPx
                var curFontSize = 36
                var curBold = false
                var curItalic = false

                fun flushLine() {
                    if (lineBuffer.isNotEmpty()) {
                        val lineH = (curFontSize * 1.35f).toInt().coerceAtLeast(14)
                        outCurY += lineH
                        rb.addReflowTextLine(
                            RgReflowTextLineObj(
                                text = lineBuffer.toString().trimEnd(),
                                xBegin = marginPx,
                                yBegin = outCurY - lineH,
                                xEnd = curX,
                                yEnd = outCurY,
                                fontSize = curFontSize,
                                isBold = curBold,
                                isItalic = curItalic
                            )
                        )
                        lineBuffer = StringBuilder()
                        curX = marginPx
                    }
                }

                for (obj in block.objs) {
                    if (obj !is RgTextLineObj) continue
                    for (w in obj.words) {
                        val scaledFont = (w.fontSize * fontScale).toInt().coerceAtLeast(12)
                        val wordText = w.asString()
                        val wordW = ((w.xEnd - w.xBegin) * fontScale).toInt().coerceAtLeast(wordText.length * scaledFont / 2)
                        val spaceW = (scaledFont / 3).coerceAtLeast(4)
                        val firstFont = w.chars.firstOrNull()?.textObj?.fontObj
                        curFontSize = scaledFont
                        curBold = firstFont?.isBold ?: false
                        curItalic = firstFont?.isItalic ?: false

                        if (curX > marginPx && curX + wordW > marginPx + marginedWidth) {
                            flushLine()
                        }
                        if (lineBuffer.isNotEmpty()) {
                            lineBuffer.append(' ')
                            curX += spaceW
                        }
                        lineBuffer.append(wordText)
                        curX += wordW
                    }
                }
                flushLine()
                if (rb.reflowLines.isNotEmpty()) {
                    reflowBlocks.add(rb)
                    outCurY += blockSpacing
                }
            } else if (block.type == RgBlockObj.BLOCKTYPE_TABLE || block.type == RgBlockObj.BLOCKTYPE_GRAPHIC) {
                val oldW = (block.xEnd - block.xBegin).coerceAtLeast(1)
                val oldH = (block.yEnd - block.yBegin).coerceAtLeast(1)
                val newW = minOf(oldW, marginedWidth)
                val newH = (oldH * newW) / oldW
                val rb = RgReflowBlockObj(
                    type = block.type,
                    xBegin = marginPx,
                    yBegin = outCurY,
                    xEnd = marginPx + marginedWidth,
                    yEnd = outCurY + newH,
                    scaleNumerator = newW,
                    scaleDenominator = oldW,
                    translateX = marginPx + (marginedWidth - newW) / 2 - (block.xBegin * newW) / oldW,
                    translateY = outCurY - (block.yBegin * newW) / oldW
                )
                for (obj in block.objs) {
                    when (obj) {
                        is RgTextLineObj -> rb.tableLines.add(obj)
                        is RgPathColl -> rb.pathColls.add(obj)
                        is RgImageColl -> rb.imageColls.add(obj)
                    }
                }
                reflowBlocks.add(rb)
                outCurY += newH + blockSpacing
            }
        }
        return reflowBlocks
    }

    fun isBulleted(line: RgTextLineObj): Boolean {
        val firstWord = line.words.firstOrNull() ?: return false
        val s = firstWord.asString()
        if (s.isEmpty()) return false
        val ch = s[0]
        if (ch in setOf('-', '\u2013', '\u2014', '+', '*', '\u2022', '\u25CF', '\u25AA', '\u2023')) {
            return s.length <= 2
        }
        if (s.endsWith(".") || s.endsWith(")")) {
            val core = s.dropLast(1)
            if (core.isNotEmpty() && core.length <= 3 && core.all { it.isDigit() || it in "ivxIVX" }) {
                return true
            }
        }
        return false
    }

    fun isDotLeader(line: RgTextLineObj): Boolean {
        return line.words.any { word -> word.chars.count { it.unicodeValue == '.' } >= 5 }
    }

    companion object {
        const val RESOLUTION = 300
        const val MEDSPACEPAD = 30
        const val SMALLSPACEPAD = 20
        const val TABLEPAD = 10
    }
}
