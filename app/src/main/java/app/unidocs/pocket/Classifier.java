package app.unidocs.pocket;

import java.util.Locale;
import org.json.JSONArray;
import java.util.regex.Pattern;

final class Classifier {
    private enum Rule {
        INVOICE("Invoice","\\b(invoice|tax invoice|bill of supply)\\b","\\b(amount due|balance due|due date|subtotal|gstin|invoice (no|number)|total amount)\\b"),
        RECEIPT("Receipt","\\b(receipt|payment received|paid in full)\\b","\\b(amount paid|paid in full|payment method|transaction id|receipt (no|number)|total paid|cash|card payment)\\b"),
        TICKET("Ticket","\\b(ticket|boarding pass|e.ticket)\\b","\\b(pnr|seat|flight|coach|departure|ticket number|admit one)\\b"),
        BOOKING("Booking","\\b(booking|reservation|hotel confirmation)\\b","\\b(check.in|check.out|confirmation number|booking id|reservation number|guest name)\\b"),
        FINANCE("Finance","\\b(bank statement|account statement|salary slip|payslip|credit card statement|income tax return|balance sheet|budget|financial report)\\b","\\b(opening balance|closing balance|account number|debit|credit|net pay|gross pay|earnings|assessment year|total income|assets|expenses|revenue)\\b"),
        IDENTITY("Identity","\\b(passport|aadhaar|aadhar|permanent account number|pan card|driving licen[cs]e|driver.s licen[cs]e|identity card|voter id)\\b","\\b(date of birth|dob|nationality|surname|issuing authority|government of india|father.s name|expiry date|date of issue)\\b"),
        LETTERS("Letters","\\b(dear (sir|madam|mr|mrs|ms|dr|[a-z]+)|to whom it may concern|cover letter|resignation letter|offer letter)\\b","\\b(sincerely|faithfully|regards|yours truly|respectfully|i am writing|we are pleased)\\b"),
        ARTICLES("Articles","\\b(article|journal|abstract|research paper|opinion piece|editorial|published by)\\b","\\b(references|doi|keywords|methodology|bibliography|published|byline|author)\\b"),
        EDUCATION("Education","\\b(transcript|syllabus|report card|mark ?sheet|course outline|certificate of completion)\\b","\\b(semester|grade|student|university|credits|learning outcomes|academic year)\\b"),
        LEGAL("Legal","\\b(agreement|contract|affidavit|lease deed|legal notice|power of attorney)\\b","\\b(parties|hereby|governing law|signatory|witness|termination|jurisdiction|executed)\\b"),
        TRAVEL("Travel","\\b(itinerary|travel plan|trip itinerary)\\b","\\b(departure|arrival|hotel|flight|train|accommodation)\\b");
        final String label; final Pattern title,evidence;
        Rule(String label,String title,String evidence){this.label=label;this.title=Pattern.compile(title);this.evidence=Pattern.compile(evidence);}
    }
    static JSONArray labels(){
        JSONArray labels=new JSONArray();
        for(Rule rule:Rule.values())labels.put(rule.label);
        return labels;
    }
    static boolean valid(String label){
        if(label.isEmpty())return true;
        for(Rule rule:Rule.values())if(rule.label.equals(label))return true;
        return false;
    }
    static String group(String label){
        if(label.equals("Invoice")||label.equals("Receipt"))return "Finance";
        if(label.equals("Ticket")||label.equals("Booking"))return "Travel";
        return label;
    }
    static String searchLabels(String label){
        String group=group(label);
        return group.equals(label)?label:label+" "+group;
    }
    static String[] classify(String name,String body){
        String heading=(name+" "+body.substring(0,Math.min(body.length(),360))).toLowerCase(Locale.ROOT).replace('_',' ').replace('-',' ');
        String text=body.toLowerCase(Locale.ROOT);
        for(Rule rule:Rule.values()){
            var title=rule.title.matcher(heading); var evidence=rule.evidence.matcher(text);
            if(title.find()&&evidence.find())return new String[]{rule.label,"Matched “"+title.group()+"” and “"+evidence.group()+"”."};
        }
        return new String[]{"",""};
    }
}
