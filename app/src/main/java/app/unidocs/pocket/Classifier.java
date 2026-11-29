package app.unidocs.pocket;

import java.util.Locale;
import java.util.regex.Pattern;

final class Classifier {
    private enum Rule {
        INVOICE("Invoice","\\b(invoice|tax invoice|bill of supply)\\b","\\b(amount due|balance due|due date|subtotal|gstin|invoice (no|number)|total amount)\\b"),
        RECEIPT("Receipt","\\b(receipt|payment received|paid in full)\\b","\\b(amount paid|paid in full|payment method|transaction id|receipt (no|number)|total paid|cash|card payment)\\b"),
        TICKET("Ticket","\\b(ticket|boarding pass|e.ticket)\\b","\\b(pnr|seat|flight|coach|departure|ticket number|admit one)\\b"),
        BOOKING("Booking","\\b(booking|reservation|hotel confirmation)\\b","\\b(check.in|check.out|confirmation number|booking id|reservation number|guest name)\\b");
        final String label; final Pattern title,evidence;
        Rule(String label,String title,String evidence){this.label=label;this.title=Pattern.compile(title);this.evidence=Pattern.compile(evidence);}
    }
    static String[] classify(String name,String body){
        String heading=(name+" "+body.substring(0,Math.min(body.length(),360))).toLowerCase(Locale.ROOT).replace('_',' ');
        String text=body.toLowerCase(Locale.ROOT);
        for(Rule rule:Rule.values()){
            var title=rule.title.matcher(heading); var evidence=rule.evidence.matcher(text);
            if(title.find()&&evidence.find())return new String[]{rule.label,"Matched “"+title.group()+"” and “"+evidence.group()+"”."};
        }
        return new String[]{"",""};
    }
}
