package app.unidocs.pocket;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;

final class Classifier {
    static final class Result {
        final String label,suggestion,reason;
        Result(String label,String suggestion,String reason){
            this.label=label;this.suggestion=suggestion;this.reason=reason;
        }
    }
    private static final Result EMPTY=new Result("","","");
    private enum Rule {
        INVOICE("Invoice","Finance","tax invoice|invoice|bill of supply","billing fields",
            "amount due|balance due","subtotal|sub total","gstin|taxable value","due date","total amount"),
        RECEIPT("Receipt","Finance","payment receipt|receipt|payment received|paid in full","payment fields",
            "amount paid|total paid","payment method|card payment|cash","transaction id|transaction reference","payment date"),
        BANK("Bank statement","Finance","bank statement|account statement|statement of account|credit card statement","account and balance fields",
            "opening balance|balance brought forward","closing balance|ending balance","account number|account no","debit|credit(?! card statement)","statement period"),
        PAYSLIP("Payslip","Finance","pay ?slip|salary slip|pay stub|earnings statement","payroll fields",
            "net pay|net salary|take home pay","gross pay|gross salary|gross earnings","employee id|employee number","basic salary|basic pay","pay period|salary month","deductions"),
        TAX("Tax return","Finance","income tax return|tax return|itr(?: [1-7v])?|form 1040","tax filing fields",
            "assessment year|tax year","taxable income|total income","filing status|acknowledg(?:e)?ment number","tax payable|tax refund","deductions claimed"),
        POLICY("Insurance policy","Finance","insurance policy|policy schedule|certificate of insurance|motor insurance|health insurance|life insurance","policy and coverage fields",
            "policy number|policy no","sum insured|sum assured|coverage limit","policyholder|policy holder|insured person","premium|premium amount","period of insurance|policy period","beneficiary|nominee"),
        TICKET("Ticket","Travel","ticket|boarding pass","ticket and departure fields",
            "pnr|reservation code","seat|berth","flight|coach","departure|admit one"),
        BOOKING("Booking","Travel","booking(?! (?:id|number))|reservation(?! (?:id|number))|hotel confirmation","reservation fields",
            "check in|check out","confirmation number|booking id|reservation number","guest name|guest details","nights"),
        FINANCE("Finance","Finance","balance sheet|budget|financial report","financial totals",
            "assets|liabilities","expenses|revenue","total income","earnings"),
        IDENTITY("Identity","Identity","passport|aadhaar|aadhar|permanent account number|pan card|driving licen[cs]e|driver.s licen[cs]e|identity card|voter id","identity fields",
            "date of birth|dob","nationality|surname","issuing authority|government of india","father.s name","expiry date|date of issue"),
        LETTERS("Letters","Letters","dear [a-z]+|to whom it may concern|cover letter|resignation letter|offer letter","correspondence cues",
            "sincerely|faithfully|regards|yours truly|respectfully","i am writing|we are pleased"),
        ARTICLES("Articles","Articles","article|journal|abstract|research paper|opinion piece|editorial|published by","publication fields",
            "references|bibliography","doi","keywords","methodology","byline|author"),
        EDUCATION("Education","Education","transcript|syllabus|report card|mark ?sheet|course outline|certificate of completion","academic fields",
            "semester|academic year","grade|credits","student|university","learning outcomes"),
        LEGAL("Legal","Legal","agreement|contract|affidavit|lease deed|legal notice|power of attorney","legal clauses",
            "parties|hereby","governing law|jurisdiction","signatory|witness|executed","termination"),
        TRAVEL("Travel","Travel","itinerary|travel plan|trip itinerary","itinerary fields",
            "departure|arrival","flight|train","hotel|accommodation");

        final String label,group,description;
        final Pattern title,fields;
        final int fieldCount;
        Rule(String label,String group,String title,String description,String...fields){
            this.label=label;this.group=group;this.description=description;this.fieldCount=fields.length;
            this.title=Pattern.compile("\\b(?:"+title+")\\b");
            this.fields=Pattern.compile("\\b(?:("+String.join(")|(",fields)+"))\\b");
        }
        int evidence(String text){
            Matcher matches=fields.matcher(text);
            int seen=0;
            while(matches.find()){
                for(int i=1;i<=fieldCount;i++)if(matches.start(i)>=0){seen|=1<<(i-1);break;}
                if(Integer.bitCount(seen)>=3)return 3;
            }
            return Integer.bitCount(seen);
        }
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
        for(Rule rule:Rule.values())if(rule.label.equals(label))return rule.group;
        return label;
    }
    static String searchLabels(String label){
        String group=group(label);
        return group.equals(label)?label:label+" "+group;
    }
    private static final Pattern SPACING=Pattern.compile("[\\p{Zs}\\t]+");
    private static String normalize(String text){
        return SPACING.matcher(text.toLowerCase(Locale.ROOT).replace('_',' ').replace('-',' ')).replaceAll(" ");
    }
    static Result classify(String name,String body){
        // Sample the beginning and ending so long attachments and closing signatures stay inexpensive.
        String sample=body.length()<=16384?body:body.substring(0,12288)+"\n"+body.substring(body.length()-4096);
        String text=normalize(sample),filename=normalize(name);
        String heading=text.substring(0,Math.min(360,text.length()));
        Rule best=null;
        int highest=0,runnerUp=0,bestTitle=0,bestFields=0;
        for(Rule rule:Rule.values()){
            Matcher named=rule.title.matcher(filename);
            String titlePhrase=named.find()?named.group():null;
            int title=titlePhrase==null?0:5;
            Matcher match=rule.title.matcher(heading);
            while(match.find()){
                int start=match.start();
                int lineBreak=heading.lastIndexOf('\n',start);
                boolean prominent=start<12||(lineBreak>=0&&heading.substring(lineBreak+1,start).trim().isEmpty());
                int weight=prominent?6:2;
                if(weight>title){title=weight;titlePhrase=match.group();}
                if(prominent)break;
            }
            // A phrase used as the title cannot also supply a supporting field.
            int fields=rule.evidence(titlePhrase==null?text:text.replace(titlePhrase," "));
            // A weak mention alone is noise. Distinct fields without a title can still warrant review.
            if(title==0&&fields<2)continue;
            if(title==2&&fields==0)continue;
            int score=title+fields*3;
            if(title==0)score=Math.min(6,score);
            if(score>highest){
                runnerUp=highest;highest=score;best=rule;bestTitle=title;bestFields=fields;
            }else runnerUp=Math.max(runnerUp,score);
        }
        if(best==null)return EMPTY;
        String cue=bestTitle==6?"Document heading":bestTitle==5?"Filename":bestTitle==2?"Opening text":"";
        String reason=bestFields==0?cue+" suggests this type.":cue.isEmpty()?
            "Matched "+best.description+".":cue+" and "+best.description+" match.";
        boolean decisive=bestTitle>0&&bestFields>0&&highest>=8&&highest-runnerUp>=3;
        if(decisive)return new Result(best.label,"",reason);
        if(runnerUp>0&&highest-runnerUp<3)reason="Several categories have similar evidence.";
        return new Result("",best.label,reason);
    }
}
