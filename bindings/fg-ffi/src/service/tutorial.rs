use super::*;

impl Service {
    /// Returns whether the beginner guide has been completed for this data
    /// root. The guide copy itself is owned by the Compose string resources.
    pub(super) fn tutorial_get(&self) -> Result<Value> {
        let completed = fg_core::tutorial::completed(&self.root);
        Ok(json!({ "completed": completed }))
    }

    /// Persists that the user finished or dismissed the beginner guide.
    pub(super) fn tutorial_complete(&self) -> Result<Value> {
        fg_core::tutorial::mark_completed(&self.root)?;
        Ok(json!({ "completed": true }))
    }
}
