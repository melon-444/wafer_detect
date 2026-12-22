package com.melon.wafer_detect.export;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.google.gson.stream.JsonWriter;
import com.melon.wafer_detect.algorithm.Detector.*;
import java.awt.geom.Rectangle2D;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
import javax.xml.stream.*;

public final class AnnotationExporter {
    private AnnotationExporter() {}

    public enum Format {
        YOLO("AnnotationExporter.yolo_boxes"), OBB("AnnotationExporter.yolo_obb_rotated"),
        COCO("COCO · JSON"), VOC("Pascal VOC · XML"), RENDER("AnnotationExporter.rendered_png");
        private final String label;
        Format(String label) { this.label=label; }
        @Override public String toString() { return tr(label); }
    }
    public record Options(Format format,boolean includeNormal,boolean copyImages,boolean showGroups) {
        public Options(Format format,boolean includeNormal,boolean copyImages) {
            this(format,includeNormal,copyImages,false);
        }
    }
    public record Source(Path file,Result result) {}
    public record Summary(Path directory,int images,int annotations) {}

    private record Item(Source source,String stem,String filename,List<Hit> hits) {
        int width() { return source.result.width(); }
        int height() { return source.result.height(); }
    }

    private static String name(Kind kind) {
        return switch(kind) {
            case NORMAL -> "normal";
            case MOVED -> "shifted_or_rotated";
            case MISSING -> "missing";
            case BROKEN -> "broken";
        };
    }

    public static Summary write(Path parent,List<Source> sources,Options options,IntConsumer progress)
            throws IOException {
        var classes=Arrays.stream(Kind.values()).filter(k->options.includeNormal || k!=Kind.NORMAL).toList();
        List<Item> items=new ArrayList<>();
        Set<String> used=new HashSet<>();
        for (var source:sources) {
            var result=source.result;
            if (result==null || !result.ok()) continue;
            if (result.width()<=0 || result.height()<=0) throw new IOException(tr("AnnotationExporter.invalid_source_size"));
            String base=source.file.getFileName().toString();
            int dot=base.lastIndexOf('.');
            String original=dot>0?base.substring(0,dot):base;
            String stem=original;
            for (int n=2;!used.add(stem.toLowerCase(Locale.ROOT));n++) stem=original+"_"+n;
            items.add(new Item(source,stem,stem+base.substring(original.length()),
                    result.hits().stream().filter(h->classes.contains(h.kind())).toList()));
        }
        if (items.isEmpty()) throw new IOException(tr("AnnotationExporter.no_successful_inspections"));
        Path dir=Files.createTempDirectory(parent,"WaferLab-"+options.format.name()+"-");
        Path pending=Files.createFile(dir.resolve("INCOMPLETE"));
        boolean voc=options.format==Format.VOC;
        Path images=dir.resolve(voc?"JPEGImages":"images");
        if (options.copyImages) Files.createDirectory(images);
        Path labels=Files.createDirectory(dir.resolve(switch(options.format) {
            case VOC -> "Annotations";
            case COCO -> "annotations";
            case RENDER -> "rendered";
            default -> "labels";
        }));
        Files.write(dir.resolve("classes.txt"),classes.stream().map(AnnotationExporter::name).toList());
        if (voc) {
            Path sets=Files.createDirectories(dir.resolve("ImageSets/Main"));
            Files.write(sets.resolve("trainval.txt"),items.stream().map(Item::stem).toList());
        }
        int count=0,done=0;
        try (var csv=Files.newBufferedWriter(dir.resolve("measurements.csv"));
             var manifest=Files.newBufferedWriter(dir.resolve("images.csv"))) {
            csv.write("\uFEFFimage,object_index,class,template,center_x_px,center_y_px,expected_x_px,expected_y_px,dx_px,dy_px,angle_deg_ccw,hmt_score\n");
            manifest.write("\uFEFFimage,original_name,width,height,objects\n");
            for (var item:items) {
                if (options.copyImages) Files.copy(item.source.file,images.resolve(item.filename));
                manifest.write(quote(item.filename)+","+quote(item.source.file.getFileName().toString())+","
                        +item.width()+","+item.height()+","+item.hits.size()+"\n");
                switch (options.format) {
                    case YOLO,OBB -> yolo(item,labels.resolve(item.stem+".txt"),classes,options.format==Format.OBB);
                    case VOC -> voc(item,labels.resolve(item.stem+".xml"));
                    case RENDER -> BoxRenderer.write(item.source,item.hits,options.showGroups,labels.resolve(item.stem+".png"));
                    case COCO -> { /* The full set shares one JSON file. */ }
                }
                int id=0;
                for (Hit hit:item.hits) {
                    var ref=hit.expected();
                    String pose=hit.matched()?hit.dx()+","+hit.dy()+","+hit.angle():",,";
                    if (hit.reviewedAs()!=null) pose=(hit.centerX()-ref.getCenterX())+","
                            +(hit.centerY()-ref.getCenterY())+","+hit.angle();
                    csv.write(quote(item.filename)+","+(++id)+","+name(hit.kind())+","+quote(hit.template())+","
                            +hit.centerX()+","+hit.centerY()+","+ref.getCenterX()+","+ref.getCenterY()+","
                            +pose+","+(Double.isNaN(hit.score())?"":hit.score())+"\n");
                }
                count+=id;
                progress.accept(++done);
            }
        }
        if (options.format==Format.COCO) coco(items,labels.resolve("instances.json"),classes);
        Files.delete(pending);
        return new Summary(dir,done,count);
    }

    private static String quote(String value) {
        if (!value.isEmpty() && "=+-@\r\t".indexOf(value.charAt(0))>=0) value="'"+value;
        return "\""+value.replace("\"","\"\"")+"\"";
    }

    private static Rectangle2D bounds(Item item,Hit hit) {
        double[] p=hit.corners();
        var rect=new Rectangle2D.Double(p[0],p[1],0,0);
        for (int i=2;i<p.length;i+=2) rect.add(p[i],p[i+1]);
        return rect.createIntersection(new Rectangle2D.Double(0,0,item.width(),item.height()));
    }

    // Scale about the measured center when an oriented corner crosses the image edge.
    // Clipping each corner independently would turn the rectangle into a trapezoid.
    private static double[] oriented(Item item,Hit hit) {
        var p=hit.corners();
        double cx=hit.centerX(),cy=hit.centerY(),factor=1;
        for (int i=0;i<8;i+=2) {
            double dx=p[i]-cx,dy=p[i+1]-cy;
            if (dx!=0) factor=Math.min(factor,(dx<0?-cx:item.width()-cx)/dx);
            if (dy!=0) factor=Math.min(factor,(dy<0?-cy:item.height()-cy)/dy);
        }
        for (int i=0;i<8;i+=2) {
            p[i]=(cx+factor*(p[i]-cx))/item.width();
            p[i+1]=(cy+factor*(p[i+1]-cy))/item.height();
        }
        return p;
    }

    private static void yolo(Item item,Path path,List<Kind> classes,boolean obb) throws IOException {
        try (var out=new Formatter(Files.newBufferedWriter(path),Locale.ROOT)) {
            for (var h:item.hits) {
                out.format("%d",classes.indexOf(h.kind()));
                if (obb) {
                    for (double n:oriented(item,h)) out.format(" %.9f",Math.max(0,Math.min(1,n)));
                } else {
                    var b=bounds(item,h);
                    out.format(" %.9f %.9f %.9f %.9f",b.getCenterX()/item.width(),b.getCenterY()/item.height(),
                            b.getWidth()/item.width(),b.getHeight()/item.height());
                }
                out.format("%n");
            }
            out.flush();
            if (out.ioException()!=null) throw out.ioException();
        }
    }

    private static void coco(List<Item> items,Path path,List<Kind> classes) throws IOException {
        try (var json=new JsonWriter(Files.newBufferedWriter(path))) {
            json.beginObject().name("info").beginObject().name("description").value("WaferLab").endObject();
            json.name("categories").beginArray();
            for (Kind k:classes) {
                json.beginObject().name("id").value(classes.indexOf(k)+1).name("name").value(name(k))
                        .name("supercategory").value("die").endObject();
            }
            json.endArray().name("images").beginArray();
            int id=0;
            for (var item:items) {
                json.beginObject().name("id").value(++id).name("file_name").value(item.filename)
                        .name("width").value(item.width()).name("height").value(item.height()).endObject();
            }
            json.endArray().name("annotations").beginArray();
            int imageId=0;
            id=0;
            for (var item:items) {
                imageId++;
                for (var h:item.hits) {
                    var b=bounds(item,h);
                    json.beginObject().name("id").value(++id).name("image_id").value(imageId)
                            .name("category_id").value(classes.indexOf(h.kind())+1)
                            .name("bbox").beginArray().value(b.getX()).value(b.getY())
                            .value(b.getWidth()).value(b.getHeight()).endArray()
                            .name("area").value(b.getWidth()*b.getHeight()).name("iscrowd").value(0)
                            .endObject();
                }
            }
            json.endArray().endObject();
        }
    }

    private static void tag(XMLStreamWriter xml,String key,Object value) throws XMLStreamException {
        xml.writeStartElement(key);
        xml.writeCharacters(value.toString());
        xml.writeEndElement();
    }

    private static void voc(Item item,Path path) throws IOException {
        try (var out=Files.newBufferedWriter(path)) {
            XMLStreamWriter x=XMLOutputFactory.newFactory().createXMLStreamWriter(out);
            x.writeStartDocument("UTF-8","1.0");
            x.writeStartElement("annotation");
            tag(x,"folder","JPEGImages");
            tag(x,"filename",item.filename);
            x.writeStartElement("size");
            tag(x,"width",item.width());
            tag(x,"height",item.height());
            tag(x,"depth",item.source.result.channels());
            x.writeEndElement();
            tag(x,"segmented",0);
            for (var hit:item.hits) {
                var b=bounds(item,hit);
                x.writeStartElement("object");
                tag(x,"name",name(hit.kind()));
                tag(x,"pose","Unspecified");
                tag(x,"truncated",0);
                tag(x,"difficult",0);
                x.writeStartElement("bndbox");
                tag(x,"xmin",(int)Math.floor(b.getMinX())+1);
                tag(x,"ymin",(int)Math.floor(b.getMinY())+1);
                tag(x,"xmax",(int)Math.ceil(b.getMaxX()));
                tag(x,"ymax",(int)Math.ceil(b.getMaxY()));
                x.writeEndElement();
                x.writeEndElement();
            }
            x.writeEndElement();
            x.writeEndDocument();
            x.close();
        } catch(XMLStreamException ex) { throw new IOException(ex); }
    }
}
