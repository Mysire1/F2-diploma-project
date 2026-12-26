#!/usr/bin/env python3
import io
import re
import subprocess
import sys
import zipfile

FONT = '<w:rFonts w:ascii="{0}" w:hAnsi="{0}" w:eastAsia="{0}" w:cs="{0}"/>'
SERIF = FONT.format("Times New Roman")
MONO = FONT.format("Courier New")
BLACK = '<w:color w:val="000000"/>'


def paragraph(style, name, ppr, rpr="", based="Normal"):
    return (f'<w:style w:type="paragraph" w:customStyle="1" w:styleId="{style}"><w:name w:val="{name}"/>'
            f'<w:basedOn w:val="{based}"/><w:qFormat/><w:pPr>{ppr}</w:pPr><w:rPr>{rpr}</w:rPr></w:style>')


def heading(level):
    align = "center" if level == 1 else "both"
    indent = "" if level == 1 else '<w:ind w:firstLine="709"/>'
    page = "<w:pageBreakBefore/>" if level == 1 else ""
    return (f'<w:style w:type="paragraph" w:styleId="Heading{level}"><w:name w:val="heading {level}"/>'
            f'<w:basedOn w:val="Normal"/><w:next w:val="BodyText"/><w:qFormat/><w:pPr><w:keepNext/>{page}'
            f'<w:spacing w:before="240" w:after="240" w:line="360" w:lineRule="auto"/>{indent}<w:jc w:val="{align}"/>'
            f'<w:outlineLvl w:val="{level - 1}"/></w:pPr><w:rPr>{SERIF}<w:b/>{BLACK}<w:sz w:val="28"/>'
            f'<w:szCs w:val="28"/></w:rPr></w:style>')


BODY = '<w:spacing w:before="0" w:after="0" w:line="360" w:lineRule="auto"/><w:ind w:firstLine="709"/><w:jc w:val="both"/>'
TIGHT = '<w:spacing w:before="0" w:after="0" w:line="240" w:lineRule="auto"/><w:ind w:firstLine="0"/>'
STYLES = {
    "BodyText": paragraph("BodyText", "Body Text", BODY),
    "FirstParagraph": paragraph("FirstParagraph", "First Paragraph", BODY, based="BodyText"),
    "Compact": paragraph("Compact", "Compact", '<w:spacing w:before="0" w:after="0" w:line="360" w:lineRule="auto"/>'
                         '<w:jc w:val="left"/>'),
    "TableText": paragraph("TableText", "Table Text", TIGHT + '<w:jc w:val="left"/>',
                           '<w:sz w:val="20"/><w:szCs w:val="20"/>'),
    "TableGap": paragraph("TableGap", "Table Gap", TIGHT, '<w:sz w:val="16"/><w:szCs w:val="16"/>'),
    "TOCHeading": paragraph("TOCHeading", "TOC Heading",
                            '<w:spacing w:before="0" w:after="240"/><w:jc w:val="center"/>', "<w:b/>" + BLACK),
    "VerbatimChar": ('<w:style w:type="character" w:customStyle="1" w:styleId="VerbatimChar">'
                     f'<w:name w:val="Verbatim Char"/><w:rPr>{MONO}</w:rPr></w:style>'),
    "SourceCode": paragraph("SourceCode", "Source Code", TIGHT + '<w:jc w:val="left"/>',
                            MONO + '<w:sz w:val="16"/><w:szCs w:val="16"/>'),
    "TableCaption": paragraph("TableCaption", "Table Caption",
                              '<w:keepNext/><w:spacing w:before="120" w:after="120" w:line="360" w:lineRule="auto"/>'
                              '<w:ind w:firstLine="0"/><w:jc w:val="left"/>'),
    "FigureCaption": paragraph("FigureCaption", "Figure Caption",
                               '<w:spacing w:before="120" w:after="240" w:line="360" w:lineRule="auto"/>'
                               '<w:ind w:firstLine="0"/><w:jc w:val="center"/>'),
    "FigureImage": paragraph("FigureImage", "Figure Image",
                             '<w:keepNext/><w:spacing w:before="240" w:after="0"/><w:ind w:firstLine="0"/>'
                             '<w:jc w:val="center"/>'),
    **{f"Heading{i}": heading(i) for i in range(1, 5)},
}
BORDER = "".join(f'<w:{side} w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
                 for side in ("top", "left", "bottom", "right", "insideH", "insideV"))
STYLES["Table"] = ('<w:style w:type="table" w:default="1" w:styleId="Table"><w:name w:val="Table"/><w:tblPr>'
                   f'<w:tblBorders>{BORDER}</w:tblBorders><w:tblCellMar><w:left w:w="70" w:type="dxa"/>'
                   '<w:right w:w="70" w:type="dxa"/></w:tblCellMar></w:tblPr></w:style>')
HEADER = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:hdr '
          'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:p><w:pPr><w:jc w:val="right"/>'
          '</w:pPr><w:r><w:fldChar w:fldCharType="begin"/></w:r><w:r><w:instrText xml:space="preserve"> PAGE '
          '</w:instrText></w:r><w:r><w:fldChar w:fldCharType="end"/></w:r></w:p></w:hdr>')
SECTION = ('<w:sectPr xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
           '<w:headerReference w:type="default" r:id="rIdPageHeader"/><w:pgSz w:w="11906" w:h="16838"/>'
           '<w:pgMar w:top="1134" w:right="567" w:bottom="1134" w:left="1701" w:header="567" w:footer="567" '
           'w:gutter="0"/><w:titlePg/></w:sectPr>')


def styles(xml):
    defaults = (f'<w:docDefaults><w:rPrDefault><w:rPr>{SERIF}<w:sz w:val="28"/><w:szCs w:val="28"/>'
                '<w:lang w:val="uk-UA"/></w:rPr></w:rPrDefault><w:pPrDefault/></w:docDefaults>')
    xml = re.sub(r"<w:docDefaults>.*?</w:docDefaults>", defaults, xml, flags=re.S)
    for style, body in STYLES.items():
        xml = re.sub(rf'<w:style [^>]*w:styleId="{style}"[^>]*>.*?</w:style>', "", xml, flags=re.S)
        xml = xml.replace("</w:styles>", body + "</w:styles>")
    return xml


def document(xml):
    xml = re.sub(r"<w:sectPr.*?</w:sectPr>|<w:sectPr[^>]*/>", "", xml, flags=re.S)
    return xml.replace("</w:body>", SECTION + "</w:body>")


def main(target, image):
    source = subprocess.run(["docker", "run", "--rm", image, "--print-default-data-file", "reference.docx"],
                            check=True, capture_output=True).stdout
    with zipfile.ZipFile(io.BytesIO(source)) as src, zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as dst:
        for name in src.namelist():
            data = src.read(name)
            if name == "word/styles.xml":
                data = styles(data.decode()).encode()
            elif name == "word/document.xml":
                data = document(data.decode()).encode()
            elif name == "word/_rels/document.xml.rels":
                data = data.decode().replace("</Relationships>", '<Relationship Id="rIdPageHeader" Type="http://schemas'
                                             '.openxmlformats.org/officeDocument/2006/relationships/header" '
                                             'Target="pageheader.xml"/></Relationships>').encode()
            elif name == "[Content_Types].xml":
                data = data.decode().replace("</Types>", '<Override PartName="/word/pageheader.xml" ContentType='
                                             '"application/vnd.openxmlformats-officedocument.wordprocessingml.header'
                                             '+xml"/></Types>').encode()
            dst.writestr(name, data)
        dst.writestr("word/pageheader.xml", HEADER)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
