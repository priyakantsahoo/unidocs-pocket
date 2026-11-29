package app.unidocs.pocket;

import static org.junit.Assert.*;
import org.junit.Test;

public class WeightedClassificationTest {
    @Test public void documentPurposeOutweighsIncidentalMentions(){
        String[][] cases={
            {"statement.pdf","Bank statement. Opening balance and closing balance. Invoice number 821 appears in a transaction.","Bank statement"},
            {"notes.pdf","Payment received. Tax invoice reference 314. Amount due: 0. Amount paid in full.","Receipt"},
            {"DOC-301.pdf","Monthly bank   statement\nAccount number: 8899\nOpening balance 200. Closing balance 300.","Bank statement"},
            {"file.xlsx","Salary slip for April. Employee ID. Gross salary. Net pay.","Payslip"},
            {"monthly.pdf","PAY STUB\nPay period ending April. Basic salary and deductions.","Payslip"},
            {"forward.pdf","Income tax return. Assessment year. Total income. Tax payable.","Tax return"},
            {"file.pdf","ITR-2 acknowledgment number: 001. Taxable income for the assessment year.","Tax return"},
            {"attachment.docx","Motor insurance policy schedule. Premium, sum insured and period of insurance.","Insurance policy"},
            {"signed.pdf","Certificate of insurance. Policyholder. Coverage limit. Policy number.","Insurance policy"},
            {"invoice.pdf","Tax invoice from the repair shop. Amount due 250, subtotal 200.","Invoice"},
            {"invite.md","Dear Ravi, the invoice is enclosed. Yours sincerely, Dev.","Letters"},
            {"minutes.md","The team met for an afternoon walk.",""}
        };
        for(String[] example:cases){
            Classifier.Result result=Classifier.classify(example[0],example[1]);
            assertEquals(example[0],example[2],result.label);
            assertEquals(example[0],"",result.suggestion);
        }
    }

    @Test public void weakAndConflictingEvidenceNeedsReview(){
        String[][] cases={
            {"April_payslip.pdf","","Payslip"},
            {"policy-schedule.doc","","Insurance policy"},
            {"scan.pdf","Opening balance 100. Closing balance 101.","Bank statement"},
            {"scan.pdf","Tax invoice\nAmount due\nPayment receipt\nAmount paid","Invoice"},
            {"notes.pdf","Credit card statement","Bank statement"},
            {"scan.pdf","Premium premium premium premium",""},
            {"document.pdf","",""}
        };
        for(String[] example:cases){
            Classifier.Result result=Classifier.classify(example[0],example[1]);
            assertEquals(example[0],"",result.label);
            assertEquals(example[0],example[2],result.suggestion);
        }
        Classifier.Result privateLetter=Classifier.classify("scan.pdf","Dear Priya, I am writing about your case. Yours sincerely.");
        assertEquals("Letters",privateLetter.label);
        assertFalse(privateLetter.reason.toLowerCase().contains("priya"));
    }
}
