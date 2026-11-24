package app.luma.lint

import com.android.tools.lint.client.api.IssueRegistry
import com.android.tools.lint.client.api.Vendor
import com.android.tools.lint.detector.api.CURRENT_API

class PerformanceIssueRegistry : IssueRegistry() {
    override val api = CURRENT_API
    override val minApi = CURRENT_API
    override val issues = PerformanceDetector.issues
    override val vendor = Vendor(vendorName = "Gallery", identifier = "app.luma")
}
