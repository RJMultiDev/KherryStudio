package studio.kherry

internal fun verifyWindowsPdfExtraction() {
    val stream = "BT /F1 18 Tf 40 100 Td (Kherry Native PDF) Tj ET\n"
    val objects = listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        "<< /Length ${stream.length} >>\nstream\n${stream}endstream",
    )
    val pdf = buildString {
        append("%PDF-1.4\n")
        val offsets = objects.mapIndexed { index, body ->
            length.also { append("${index + 1} 0 obj\n$body\nendobj\n") }
        }
        val xref = length
        append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { append("${it.toString().padStart(10, '0')} 00000 n \n") }
        append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    }.encodeToByteArray()
    check(extractPdf(pdf).trim() == "Kherry Native PDF")
    println("KherryStudio Windows Native extracted text from PDF through PDFium")
}
