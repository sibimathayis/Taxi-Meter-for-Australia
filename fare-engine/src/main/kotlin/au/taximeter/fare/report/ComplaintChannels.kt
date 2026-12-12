package au.taximeter.fare.report

/**
 * Where a passenger reports a taxi fare problem in one state or territory (KAN-37).
 * Checked against each regulator's own pages on 2026-12-12; see the README for sources.
 */
data class ComplaintChannel(
    val state: String,
    /** Who handles it, for example `NSW Point to Point Transport Commissioner`. */
    val regulator: String,
    /** A phone number to call, or null if the regulator lists none for this. */
    val phone: String? = null,
    /** Label for [phone], for example `Taxi Fare Hotline (24 hours)`. */
    val phoneLabel: String? = null,
    /** The online complaint form or page, or null. */
    val url: String? = null,
    /** An email address complaints go to, or null. */
    val email: String? = null,
    /** What to do, in order, for example "Contact the taxi company first". */
    val steps: List<String>,
)

object ComplaintChannels {
    private val channels = listOf(
        ComplaintChannel(
            state = "NSW",
            regulator = "NSW Point to Point Transport Commissioner",
            phone = "1800 500 410",
            phoneLabel = "Taxi Fare Hotline (24 hours)",
            url = "https://www.pointtopoint.nsw.gov.au/what-a-service-provider/find-a-service-provider/taxi-service-providers/taxi-fare-hotline/contact",
            steps = listOf(
                "Call the Taxi Fare Hotline, or use its online complaint form.",
                "Give the taxi's number plate, company, driver ID, date, time, pick-up and destination, and the amount charged.",
                "The form takes up to 3 attachments of 5 MB each: attach this report and the receipt photo.",
                "Not using the meter, overcharging and demanding a set fare are offences. The Hotline refers complaints to the taxi company for a refund.",
            ),
        ),
        ComplaintChannel(
            state = "VIC",
            regulator = "Safe Transport Victoria",
            url = "https://safetransport.vic.gov.au/support/make-a-complaint/complaints/",
            steps = listOf(
                "Use Safe Transport Victoria's online complaints form and choose the taxi industry.",
                "Give the date and time, and say whether the driver used the meter.",
                "Attach this report and the receipt photo (JPG, PNG or PDF, up to 15 MB each). Select the files last, just before you submit.",
            ),
        ),
        ComplaintChannel(
            state = "QLD",
            regulator = "Department of Transport and Main Roads",
            phone = "13 12 30",
            phoneLabel = "Transport and Main Roads",
            url = "https://www.tmr.qld.gov.au/contact-us",
            steps = listOf(
                "Contact the taxi company first: it can fix the fare for you.",
                "Also lodge a complaint with Transport and Main Roads online or on 13 12 30, so it can act against the driver.",
                "Give the taxi company, driver details, number plate, time, pick-up and destination.",
                "If the company doesn't resolve it, the Office of Fair Trading offers conciliation.",
            ),
        ),
        ComplaintChannel(
            state = "WA",
            regulator = "Department of Transport and Major Infrastructure (On-demand Transport)",
            email = "ondemandtransport@transport.wa.gov.au",
            url = "https://transport.wa.gov.au/on-demand-transport/reporting-offences",
            steps = listOf(
                "Complain to the taxi's booking service first.",
                "If you can't identify the booking service, email the details and this report to On-demand Transport with the subject \"Booking service complaint\".",
            ),
        ),
        ComplaintChannel(
            state = "SA",
            regulator = "Department for Infrastructure and Transport, Accreditation and Licensing",
            phone = "7109 8117",
            phoneLabel = "General enquiries",
            email = "dit.alcenquiries@sa.gov.au",
            url = "https://www.sa.gov.au/topics/driving-and-transport/transport-industry-services/taxi-and-passenger-transport/enquiries,-feedback-and-complaints",
            steps = listOf(
                "Contact the taxi's booking service first.",
                "If you're not happy with its response, email Accreditation and Licensing with this report.",
            ),
        ),
        ComplaintChannel(
            state = "TAS",
            regulator = "Department of State Growth (Transport Tasmania)",
            url = "https://www.service.tas.gov.au/contact-us",
            steps = listOf(
                "Contact the taxi company first, on the phone number shown in the taxi. Overcharging is a complaint for the company.",
                "If that doesn't resolve it, refer it to Service Tasmania with the date, time, place and the vehicle and driver details.",
            ),
        ),
        ComplaintChannel(
            state = "ACT",
            regulator = "Access Canberra",
            phone = "13 22 81",
            phoneLabel = "Access Canberra",
            url = "https://www.accesscanberra.act.gov.au/driving-transport-and-parking/ride-share-taxis-and-hire-car/taxi-service-accreditation",
            steps = listOf(
                "Contact the taxi's booking service first.",
                "If it isn't resolved, contact Access Canberra, which accredits taxi services, with this report.",
            ),
        ),
        ComplaintChannel(
            state = "NT",
            regulator = "Department of Logistics and Infrastructure",
            email = "cpv.compliance@nt.gov.au",
            url = "https://nt.gov.au/driving/industry/commercial-passenger-vehicles/operating-or-owning-a-commercial-passenger-vehicle/complaints-and-codes-of-conduct",
            steps = listOf(
                "Raise it with the taxi company or operator first.",
                "If you're not satisfied, fill in the commercial passenger vehicle complaint report form on the NT Government page and email it, with this report, to CPV compliance.",
            ),
        ),
    ).associateBy { it.state }

    /** The channel for [state] (for example `NSW`), or NSW's if the state isn't known. */
    fun forState(state: String): ComplaintChannel = channels[state.uppercase()] ?: channels.getValue("NSW")

    val all: Collection<ComplaintChannel> get() = channels.values
}
