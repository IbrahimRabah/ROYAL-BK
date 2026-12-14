/* Ironwork FAQs, from the company's own "about us" text.

   Adds 7 published FAQs: 3 in the GENERAL group (shown on /faq and on the contact page) and
   4 in CUSTOM_WORK (shown on /faq). They go at the end of the general list, in this order:
   /faq shows every general FAQ in one list sorted by position.

   Not run by the deploy: apply by hand with sqlcmd -d royal -f 65001.
   Re-runnable: a question that is already there (same Arabic text) is skipped, so editing
   one in the admin and running this again does not duplicate it. One transaction. */

SET XACT_ABORT ON;
SET NOCOUNT ON;

BEGIN TRANSACTION;

DECLARE @faq TABLE (
    seq         INT IDENTITY(1,1),
    topic       VARCHAR(30),
    question_ar NVARCHAR(500),
    answer_ar   NVARCHAR(2000),
    question_en NVARCHAR(500),
    answer_en   NVARCHAR(2000)
);

INSERT INTO @faq (topic, question_ar, answer_ar, question_en, answer_en) VALUES
('GENERAL',
 N'لمن تبيع رويال آيرون؟',
 N'نبيع للجميع، مقاولين وأصحاب مبانٍ وأفراد، بكميات كبيرة أو صغيرة وبأسعار منافسة. يتحدد السعر حسب المواصفات الفنية لقطاعات الحديد وعناصر التكلفة، ويعرض عليك موظفونا المختصون البدائل المناسبة للوصول لأفضل سعر وأجود منتج. ونبيع بالمتر شبابيك الحماية والبلكونات والأسوار والأبواب الداخلية والخارجية، تشكيلة كبيرة وبأسعار جملة، بالتركيب أو بدون تركيب، مع مواصفات فنية واضحة.',
 N'Who does Royal Iron sell to?',
 N'Everyone: contractors, building owners and individuals, in large or small quantities, at competitive prices. The price depends on the technical specifications of the iron sections and the cost of the job, and our specialists will show you the options that get you the best price and the best product. We sell window guards, balconies, fences and interior and exterior doors by the metre, in a wide range and at wholesale prices, with or without installation, and always with clear technical specifications.'),

('GENERAL',
 N'كيف تتم طريقة التصنيع؟',
 N'أولًا نرفع المقاسات في موقعك ونرسم الشكل بالحجم الطبيعي (واحد لواحد). ثانيًا ننفذ عينة مطابقة للرسمة المعتمدة. وبعد اعتماد العينة نكمل باقي مراحل العمل، ونسلم أعمال الحديد كاملة قبل الدهان. والجميع يعمل تحت إشراف مهندسين متخصصين. للمعاينة والمقايسة المجانية اتصل على 01033033636، ولأسعارنا أونلاين 01150500787.',
 N'How do you make the work?',
 N'First we measure on site and draw the design at full scale (one to one). Then we make a sample that matches the approved drawing. Once you approve the sample we finish the rest of the work, and hand over all the ironwork before painting. Everyone works under the supervision of specialist engineers. For a site visit and a free quote call 01033033636; for our prices online, 01150500787.'),

('GENERAL',
 N'هل أشتري بالكيلو أم بالمتر؟',
 N'الكيلو والمتر وجهان لطريقة حساب واحدة، لأن جدول أوزان الحديد يحدد وزن المتر الطولي حسب سمك السيخ. لكن من يصنع بالكيلو لا يُكافأ على وقت صنعته ولا على جودة الحديد، بل على الميزان، فيميل لاستخدام أثقل الأسياخ وأقل مجهود. أما من يصنع بالمتر فيُكافأ على صنعته، فيستخدم الأوزان المناسبة للمنتج. لذلك السؤال الحقيقي: هل تريد منتجًا عنصر تكلفته الرئيسي الوزن أم الصنعة؟ المهم أن يكون الاتفاق واضح المواصفات ومحدد القيمة والشكل، حتى تقارن بوحدة قياس واحدة ولا تدفع أكثر لتحصل على أقل.',
 N'Should I buy by the kilo or by the metre?',
 N'Kilos and metres are two sides of the same calculation: the iron weight table gives the weight of a running metre for each bar thickness. But a maker paid by the kilo is rewarded for weight, not for craftsmanship or the quality of the iron, so they tend to use the heaviest bars with the least work. A maker paid by the metre is rewarded for the craft, and uses the weights the piece actually needs. So the real question is whether you want a piece whose main cost is weight or workmanship. Either way, make sure the agreement states the specifications, design and total price, so you can compare offers in the same unit and never pay more to get less.'),

('CUSTOM_WORK',
 N'هل يستطيع أي حداد تنفيذ أشكال الفيرفورجيه؟',
 N'تنفيذ الفيرفورجيه عمل يدوي وجماعي يعتمد على مهارة كل فرد وعلى أدوات ومعدات حديثة، مع معرفة المبادئ الهندسية والحسابات الدقيقة. أي حداد يستطيع قطع الأسياخ ولحامها في أشكال بسيطة أغلبها مستقيم، وأغلب الورش مجهزة لهذه الأعمال البسيطة. لكن أشكال الفيرفورجيه ورسوماتها تحتاج أدوات خاصة ومهارات مختلفة: مبادئ هندسية، ورسم، وطرق على النار، وحسابات دقيقة، ومن الصعب أن تجتمع كلها في حداد واحد. فالمسألة هي قدرة الحداد الفعلية على التنفيذ، لا رغبته فيه.',
 N'Can any blacksmith make wrought ironwork?',
 N'Wrought ironwork is skilled team handwork that needs modern tools and equipment, engineering principles and precise calculation. Any blacksmith can cut and weld bars into simple, mostly straight shapes, and most workshops are set up for that kind of work. Wrought-iron designs need special tools and a different set of skills: engineering, drawing, forging over fire and exact calculation, and it is rare to find them all in one smith. What matters is whether the smith can actually do the work, not whether they want to.'),

('CUSTOM_WORK',
 N'كيف أتأكد أني أتعامل مع صانع فيرفورجيه محترف؟',
 N'اطلب من الصانع رسم الشكل المطلوب بالحجم الطبيعي وفقًا للمقاسات الفعلية. وإن لم يستطع، فاطلب منه تنفيذ وحدة واحدة كعينة (وحدة بلكونة، أو شباك واحد، أو ضلفة باب، أو متر من السلم) لتتأكد من قدرته على تنفيذ الشكل متناسقًا مع مقاسات موقعك. واطلب أن ترى مكان عمله ومساحته وأدواته، وتأكد من وجود موقد النار الضروري لتسخين الحديد وتشكيله. وإن رفض فاعلم أنك تتعامل مع شخص متواضع الخبرة والأدوات. ابدأ بعربون بسيط حتى تتأكد، ولا تقبل اتفاقًا غير واضح لا يحدد إجمالي ثمن المنتج.',
 N'How can I tell I am dealing with a professional wrought-iron maker?',
 N'Ask the maker to draw the design at full size, to your actual measurements. If they cannot, ask them to make one unit as a sample (one balcony section, one window, one door leaf or one metre of staircase) so you can see they can make the design fit your site. Ask to see their workshop, its size and their tools, and check that there is a forge, which is essential for heating and shaping iron. If they refuse, you are dealing with someone of limited experience and tools. Start with a small deposit until you are sure, and never accept a vague agreement that does not state the total price.'),

('CUSTOM_WORK',
 N'ما أنواع أسياخ الحديد المستخدمة في مصر لأعمال الفيرفورجيه؟',
 N'النوع الأول حديد «أطوال»: تنتجه مصانع بأساليب وآلات قديمة، ويسمى أطوال لأن طول السيخ غير ثابت، كما أن أبعاده وأطرافه غير منتظمة، وسعر الكيلو منه أقل بحوالي ٣٠٪. النوع الثاني الحديد «الموحد»: تنتجه مصانع بأساليب وآلات حديثة، ويسمى موحد لأن طول السيخ ثابت وهو ستة أمتار، وأبعاده وأطرافه منتظمة، وسعر الكيلو منه أعلى بحوالي ٣٠٪.',
 N'What kinds of iron bar are used for wrought ironwork in Egypt?',
 N'The first kind is "atwal" (random-length) iron, made in factories with older methods and machines. The bar length is not fixed and its dimensions and ends are irregular; it costs about 30% less per kilo. The second is "mowahhad" (standard) iron, made with modern methods and machines. Every bar is six metres long with regular dimensions and ends; it costs about 30% more per kilo.'),

('CUSTOM_WORK',
 N'كيف أحسب وزن السلم أو الباب أو السور أو الشبابيك أو البلكونة؟',
 N'باستخدام جدول أوزان الحديد، وهو متاح على الإنترنت ويعطي وزن المتر الطولي حسب سمك السيخ. فإذا عرفت عدد الأمتار الطولية وسمك الأسياخ المطلوبة، تستطيع بسهولة حساب وزن الحديد المطلوب للتصنيع. ويمكن لموظفينا المتخصصين الرد على أي استفسار، سواء الأسئلة العامة أو التصميمات والرسومات الهندسية المرسلة بالبريد أو على الموبايل، والتنسيق على 01033033636.',
 N'How do I work out the weight of a staircase, door, fence, window or balcony?',
 N'With an iron weight table, which you can find online: it gives the weight of a running metre for each bar thickness. If you know how many running metres are needed and the bar thickness, you can easily work out the weight of iron the job needs. Our specialists are happy to answer any question, general ones or about designs and engineering drawings sent by email or phone; call 01033033636.');

DECLARE @now DATETIMEOFFSET = SYSDATETIMEOFFSET();

INSERT INTO dbo.faq_item (scope, target_id, topic, question_ar, answer_ar, question_en, answer_en,
                          position, status, created_at, updated_at)
SELECT 'GENERAL', NULL, f.topic, f.question_ar, f.answer_ar, f.question_en, f.answer_en,
       ISNULL((SELECT MAX(position) FROM dbo.faq_item x WHERE x.scope = 'GENERAL'), -1)
         + ROW_NUMBER() OVER (ORDER BY f.seq),
       'PUBLISHED', @now, @now
FROM @faq f
WHERE NOT EXISTS (SELECT 1 FROM dbo.faq_item x WHERE x.scope = 'GENERAL' AND x.question_ar = f.question_ar);

PRINT CONCAT(@@ROWCOUNT, ' FAQs added');

COMMIT TRANSACTION;
