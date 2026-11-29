package app.unidocs.pocket;

import java.util.Locale;

enum Formats {
    PDF("PDF","pdf","application/pdf"), DOCX("Word","docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    DOC("Word","doc","application/msword"), XLSX("Excel","xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    XLS("Excel","xls","application/vnd.ms-excel"), PPTX("PowerPoint","pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    PPT("PowerPoint","ppt","application/vnd.ms-powerpoint"),
    MD("Markdown","md","text/markdown"), HTML("HTML","html","text/html");
    final String family, extension, mime;
    Formats(String family,String extension,String mime){this.family=family;this.extension=extension;this.mime=mime;}
    static Formats detect(String name,String mime){
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".txt"))return null;
        if(lower.endsWith(".markdown"))return MD;
        if(lower.endsWith(".htm"))return HTML;
        for(Formats f:values())if(lower.endsWith("."+f.extension))return f;
        for(Formats f:values())if(f.mime.equalsIgnoreCase(mime))return f;
        return null;
    }
}
